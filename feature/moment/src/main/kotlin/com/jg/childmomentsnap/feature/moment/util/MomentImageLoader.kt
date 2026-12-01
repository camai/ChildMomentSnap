package com.jg.childmomentsnap.feature.moment.util

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject

private const val MAX_IMAGE_EDGE_PX = 2048
private const val READ_CHECK_EDGE_PX = 256
private const val JPEG_QUALITY = 90

/** 분석용으로 축소한 사본만 메모리에 만든다. 원본 파일은 읽기만 한다. */
open class MomentImageLoader @Inject constructor(
    @ApplicationContext private val context: Context
) {

    /** 촬영 방향을 바로잡은 JPEG. 사진을 읽거나 해석할 수 없으면 null */
    open suspend fun load(imageUri: String): ByteArray? = withContext(Dispatchers.IO) {
        safeRunCatching {
            val uri = Uri.parse(imageUri)
            // JPEG로 다시 만들면 EXIF 방향이 사라지므로 픽셀에 먼저 반영한다.
            // 메모리를 줄이려고 축소 디코드한 뒤에 돌린다.
            readOrientation(uri)?.let { orientation ->
                decodeSampled(uri, MAX_IMAGE_EDGE_PX)?.applyOrientation(orientation)?.toJpeg()
            }
        }.getOrNull()
    }

    /** 지금도 사진을 읽고 해석할 수 있는지 작게 디코드해 확인한다. 다시 인코딩하지 않는다. */
    open suspend fun canDecode(imageUri: String): Boolean = withContext(Dispatchers.IO) {
        safeRunCatching {
            val bitmap = decodeSampled(Uri.parse(imageUri), READ_CHECK_EDGE_PX)
            bitmap?.recycle()
            bitmap != null
        }.getOrDefault(false)
    }

    private fun decodeSampled(uri: Uri, maxEdge: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null

        options.inSampleSize = calculateSampleSize(options.outWidth, options.outHeight, maxEdge)
        options.inJustDecodeBounds = false
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    /** 사진을 열 수 없으면 null, 열리지만 EXIF가 없거나 잘못됐으면 기본 방향 */
    // 라이브러리 공통 minSdk는 23이지만 앱 minSdk가 27이라 API 24 생성자를 쓸 수 있다.
    @SuppressLint("NewApi")
    private fun readOrientation(uri: Uri): Int? =
        context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
            safeRunCatching {
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        }
}

private fun Bitmap.applyOrientation(orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return this
    }
    return try {
        Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    } finally {
        recycle()
    }
}

private fun Bitmap.toJpeg(): ByteArray? =
    try {
        ByteArrayOutputStream().use { output ->
            if (compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                output.toByteArray()
            } else {
                null
            }
        }
    } finally {
        recycle()
    }

/** 긴 변이 [maxEdge] 이하가 되는 가장 작은 2의 거듭제곱 */
internal fun calculateSampleSize(
    width: Int,
    height: Int,
    maxEdge: Int = MAX_IMAGE_EDGE_PX
): Int {
    var sampleSize = 1
    while (maxOf(width, height) / sampleSize > maxEdge) sampleSize *= 2
    return sampleSize
}
