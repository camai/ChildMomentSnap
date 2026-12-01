package com.jg.childmomentsnap.feature.moment.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

private const val R = Color.RED
private const val G = Color.GREEN
private const val B = Color.BLUE
private const val W = Color.WHITE

/** 실제 JPEG 코덱과 EXIF 파서로 픽셀 위치까지 확인한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MomentImageLoaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val loader =
        MomentImageLoader(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `EXIF_8개_방향의_회전과_반전을_픽셀에_반영한다`() = runTest {
        // 저장된 픽셀은 모두 [R, G, B, W], 값은 [왼쪽 위, 오른쪽 위, 왼쪽 아래, 오른쪽 아래]
        val expected = mapOf(
            1 to listOf(R, G, B, W),
            2 to listOf(G, R, W, B),
            3 to listOf(W, B, G, R),
            4 to listOf(B, W, R, G),
            5 to listOf(R, B, G, W),
            6 to listOf(B, R, W, G),
            7 to listOf(W, G, B, R),
            8 to listOf(G, W, R, B)
        )

        expected.forEach { (orientation, quadrants) ->
            val result = load(jpegFile(orientation, width = 64, height = 32))
            val expectedSize = if (orientation >= 5) 32 to 64 else 64 to 32

            assertEquals("EXIF $orientation", expectedSize, result.width to result.height)
            assertEquals("EXIF $orientation", quadrants, result.quadrants())
        }
    }

    @Test
    fun `큰_EXIF_6_사진은_방향을_맞춰_줄이고_원본은_바꾸지_않는다`() = runTest {
        val file = jpegFile(orientation = 6, width = 3000, height = 1500)
        val original = file.readBytes()

        val result = load(file)

        assertEquals(750 to 1500, result.width to result.height)
        assertEquals(listOf(B, R, W, G), result.quadrants())
        assertTrue(loader.canDecode(file.toUriString()))
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun `EXIF가_없는_사진도_읽는다`() = runTest {
        val file = temporaryFolder.newFile().apply { writeBytes(jpegBytes(64, 32)) }

        assertEquals(listOf(R, G, B, W), load(file).quadrants())
    }

    @Test
    fun `해석할_수_없거나_삭제된_사진은_읽을_수_없다고_알린다`() = runTest {
        val broken = temporaryFolder.newFile().apply { writeText("not an image") }
        assertFalse(loader.canDecode(broken.toUriString()))
        assertNull(loader.load(broken.toUriString()))

        val deleted = jpegFile(orientation = 1, width = 64, height = 32)
        assertTrue(loader.canDecode(deleted.toUriString()))
        assertTrue(deleted.delete())
        assertFalse(loader.canDecode(deleted.toUriString()))
        assertNull(loader.load(deleted.toUriString()))
    }

    private suspend fun load(file: File): Bitmap {
        val bytes = requireNotNull(loader.load(file.toUriString()))
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    private fun File.toUriString() = Uri.fromFile(this).toString()

    private fun jpegFile(orientation: Int, width: Int, height: Int): File {
        val jpeg = jpegBytes(width, height)
        return temporaryFolder.newFile().apply {
            // SOI(2바이트) 바로 뒤에 EXIF APP1 구간을 넣는다.
            writeBytes(
                jpeg.copyOfRange(0, 2) + exifSegment(orientation) + jpeg.copyOfRange(2, jpeg.size)
            )
        }
    }

    private fun jpegBytes(width: Int, height: Int): ByteArray {
        val pixels = IntArray(width * height) { index ->
            val isLeft = index % width < width / 2
            val isTop = index / width < height / 2
            if (isTop) {
                if (isLeft) R else G
            } else {
                if (isLeft) B else W
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it))
        }.toByteArray()
    }

    /** Orientation 태그(0x0112) 하나만 있는 리틀 엔디언 EXIF */
    private fun exifSegment(orientation: Int): ByteArray = intArrayOf(
        0xFF, 0xE1, 0x00, 0x22, // APP1, 길이 34
        0x45, 0x78, 0x69, 0x66, 0x00, 0x00, // "Exif\0\0"
        0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00, // TIFF 헤더, IFD0 위치 8
        0x01, 0x00, // 항목 1개
        0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, orientation, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00 // 다음 IFD 없음
    ).map { it.toByte() }.toByteArray()

    private fun Bitmap.quadrants(): List<Int> = listOf(
        getPixel(width / 4, height / 4),
        getPixel(width * 3 / 4, height / 4),
        getPixel(width / 4, height * 3 / 4),
        getPixel(width * 3 / 4, height * 3 / 4)
    ).map(::nearestColor)

    // JPEG 손실 압축으로 색이 조금 달라지므로 가장 가까운 기준색으로 비교한다.
    private fun nearestColor(pixel: Int): Int = listOf(R, G, B, W).minBy { color ->
        val red = Color.red(pixel) - Color.red(color)
        val green = Color.green(pixel) - Color.green(color)
        val blue = Color.blue(pixel) - Color.blue(color)
        red * red + green * green + blue * blue
    }
}
