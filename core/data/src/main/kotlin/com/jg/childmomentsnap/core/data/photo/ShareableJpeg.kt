package com.jg.childmomentsnap.core.data.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 내보낼 때 원본 픽셀의 방향만 적용한다. 위치, 촬영자, 원본 파일명, EXIF를 복사하지 않는다. */
class ShareableJpeg @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun encode(
        source: String,
        forAi: Boolean,
        remote: ByteArray? = null
    ): ByteArray = withContext(Dispatchers.IO) {
        val edge = if (forAi) 1536 else 3072
        val maxBytes = (if (forAi) 2 else 12) * 1024 * 1024
        val uri = Uri.parse(source)
        fun read(): InputStream {
            if (remote != null) return ByteArrayInputStream(remote)
            if (uri.scheme == "content") {
                return context.contentResolver.openInputStream(uri) ?: throw PhotoException(PhotoFailure.ACCESS)
            }
            val file = File(uri.path ?: throw PhotoException(PhotoFailure.ACCESS)).canonicalFile
            val roots = listOfNotNull(
                File(context.noBackupFilesDir, "diary-photos"), File(context.cacheDir, "camera"),
                context.getExternalFilesDir(null), File(context.filesDir, "moment_drafts")
            )
            if (uri.scheme != "file" || roots.none { it.canonicalFile == file.parentFile }) {
                throw PhotoException(PhotoFailure.ACCESS)
            }
            return file.inputStream()
        }

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read().use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw PhotoException(PhotoFailure.INVALID)
        val size = maxOf(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        while (size / options.inSampleSize.coerceAtLeast(1) > edge) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        val orientation = safeRunCatching {
            read().use { ExifInterface(it) }.let { it.isFlipped to it.rotationDegrees }
        }.getOrDefault(false to 0)
        currentCoroutineContext().ensureActive()
        val original = read().use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw PhotoException(PhotoFailure.INVALID)
        val matrix = Matrix().apply {
            if (orientation.first) postScale(-1f, 1f)
            postRotate(orientation.second.toFloat())
        }
        val image = Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true)
        if (image !== original) original.recycle()
        try {
            for (quality in listOf(90, 80, 65, 50)) {
                currentCoroutineContext().ensureActive()
                val bytes = ByteArrayOutputStream()
                if (image.compress(Bitmap.CompressFormat.JPEG, quality, bytes) && bytes.size() <= maxBytes) {
                    return@withContext bytes.toByteArray()
                }
            }
            throw PhotoException(PhotoFailure.INVALID)
        } finally {
            image.recycle()
        }
    }
}
