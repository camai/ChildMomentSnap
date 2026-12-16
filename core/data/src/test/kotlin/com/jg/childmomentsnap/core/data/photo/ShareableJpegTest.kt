package com.jg.childmomentsnap.core.data.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareableJpegTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val encoder = ShareableJpeg(context)
    private val source = File(File(context.cacheDir, "camera"), "original-private-test.jpg")

    @After
    fun cleanup() {
        source.delete()
    }

    @Test
    fun localAndDownloadedPhotosAreOrientedAndResizedWithoutExifOrOriginalChanges() = runBlocking {
        source.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(1800, 600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff028267.toInt())
        source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        bitmap.recycle()
        ExifInterface(source).apply {
            setLatLong(37.5, 127.0)
            setAttribute(ExifInterface.TAG_ARTIST, "private-test-author")
            setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, source.name)
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2024:02:29 14:00:00")
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val original = source.readBytes()
        val metadata = ExifInterface(original.inputStream())
        assertEquals(90, metadata.rotationDegrees)
        assertArrayEquals(doubleArrayOf(37.5, 127.0), metadata.latLong, 0.000001)
        assertEquals("private-test-author", metadata.getAttribute(ExifInterface.TAG_ARTIST))

        val uri = Uri.fromFile(source).toString()
        val local = encoder.encode(uri, forAi = true)
        val downloaded = encoder.encode("family:example", forAi = true, remote = original)
        val family = encoder.encode(uri, forAi = false)
        assertArrayEquals(original, source.readBytes())
        for (result in listOf(local, downloaded, family)) {
            val isAi = result !== family
            assertTrue(result.size <= (if (isAi) 2 else 12) * 1024 * 1024)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(result, 0, result.size, size)
            assertEquals("image/jpeg", size.outMimeType)
            assertEquals(if (isAi) 300 else 600, size.outWidth)
            assertEquals(if (isAi) 900 else 1800, size.outHeight)
            val exif = ExifInterface(result.inputStream())
            assertEquals(0, exif.rotationDegrees)
            assertNull(exif.latLong)
            assertNull(exif.getAttribute(ExifInterface.TAG_ARTIST))
            assertNull(exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))
            assertNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            val raw = result.toString(Charsets.ISO_8859_1)
            assertFalse(raw.contains("private-test-author"))
            assertFalse(raw.contains(source.name))
        }
    }

    @Test
    fun invalidBytesOrOutsideReferencesAreNotForwardedAsRawData() = runBlocking {
        val invalid = runCatching {
            encoder.encode("family:example", forAi = true, remote = "not an image".toByteArray())
        }.exceptionOrNull()
        assertEquals(PhotoFailure.INVALID, (invalid as PhotoException).reason)
        for (address in listOf("https://example.invalid/photo", "file:///etc/not-a-photo")) {
            val denied = runCatching { encoder.encode(address, forAi = true) }.exceptionOrNull()
            assertEquals(PhotoFailure.ACCESS, (denied as PhotoException).reason)
        }
    }
}
