package com.jg.childmomentsnap.core.data.photo

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.database.room.DiaryDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class PhotoFailure { ACCESS, INVALID, FULL, IO }

class PhotoException(val reason: PhotoFailure) : IOException(reason.name)

/** 파일 선택 권한 대신 앱 전용 사본을 참조한다. 원본은 읽기만 한다. */
@Singleton
class DiaryPhotoStore @Inject constructor(
    @ApplicationContext private val context: Context,
    database: DiaryDatabase
) {
    private val dao = database.diaryPhotoDao()
    private val directory get() = File(context.noBackupFilesDir, "diary-photos")
    private val lock = Mutex()

    internal suspend fun removeAbandoned(): List<String> = withContext(Dispatchers.IO) {
        lock.withLock {
            val paths = dao.references()
            // 프로세스가 파일 작성 중/DB 커밋 전에 종료된 경우만 청소한다.
            val inUse = paths.toSet()
            directory.listFiles()?.forEach { file ->
                if (file.isFile && file.name.matches(storedName) && Uri.fromFile(file).toString() !in inUse) {
                    file.delete()
                }
            }
            paths
        }
    }

    /** 기존 주소 하나를 함께 쓰는 일기·초안은 원자적으로 이전한다. 실패한 주소만 다음에 재시도한다. */
    suspend fun preserveExisting(): Map<PhotoFailure, Int> = withContext(Dispatchers.IO) {
        val failures = mutableMapOf<PhotoFailure, Int>()
        val references = removeAbandoned()
        for (path in references) {
            currentCoroutineContext().ensureActive()
            if (path.isBlank()) continue
            try {
                val existing = managed(path)
                if (existing == null) {
                    write(path) { copy -> dao.preserve(path, copy) }
                } else if (!existing.canRead() || existing.length() == 0L) {
                    throw PhotoException(PhotoFailure.ACCESS)
                }
            } catch (e: PhotoException) {
                failures[e.reason] = failures.getOrDefault(e.reason, 0) + 1
            }
        }
        failures
    }

    /**
     * 파일을 완성한 뒤 DB에 반영한다. 작업 도중 취소되면 DB에 실제로 남은 참조를 확인한다.
     * previous는 편집을 시작할 때의 주소다. 본문만 수정하면 그 사이에 보존한 사본까지 유지한다.
     * 선택기로 다시 고른 원본은 같은 주소여도 새 권한으로 읽어 보관한다.
     */
    suspend fun <T> write(
        source: String,
        previous: String = "",
        downloaded: ByteArray? = null,
        reselected: Boolean = false,
        currentPath: suspend () -> String = { previous },
        commit: suspend (String) -> T
    ): T = withContext(Dispatchers.IO) {
        lock.withLock {
            // 자동 보존과 편집이 같은 잠금을 쓴다. 잠금 전에 읽은 주소로 사본을 덮어쓰지 않는다.
            val current = currentPath()
            val path = when {
                source.isBlank() -> ""
                downloaded != null -> downloaded.inputStream().use { copyImage(it) }
                source == previous && !reselected -> current
                managed(source) != null -> {
                    if (managed(source)?.canRead() != true) throw PhotoException(PhotoFailure.ACCESS)
                    source
                }
                else -> importImage(source)
            }
            try {
                currentCoroutineContext().ensureActive()
                commit(path)
            } finally {
                withContext(NonCancellable) {
                    // DB를 읽을 수 없다면 사본은 다음 정상 시작 때까지 남긴다.
                    for (candidate in setOf(path, current)) {
                        val saved = managed(candidate) ?: continue
                        if (safeRunCatching { !dao.referenced(candidate) }.getOrDefault(false)) saved.delete()
                    }
                }
            }
        }
    }

    private fun managed(source: String): File? {
        if (!source.startsWith("file:")) return null
        val file = Uri.parse(source).path?.let(::File) ?: return null
        if (file.parentFile != directory || !file.name.matches(storedName)) return null
        return file.takeIf { Uri.fromFile(it).toString() == source }
    }

    private fun open(source: String): InputStream {
        val uri = Uri.parse(source)
        return when (uri.scheme) {
            "content" -> context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
            "file", null -> {
                val file = File(uri.path ?: throw FileNotFoundException()).canonicalFile
                val cameraRoots = listOfNotNull(
                    context.getExternalFilesDir(null), File(context.cacheDir, "camera"),
                    File(context.filesDir, "moment_drafts")
                )
                if (cameraRoots.none { it.canonicalFile == file.parentFile }) throw SecurityException()
                file.inputStream()
            }
            else -> throw FileNotFoundException()
        }
    }

    private suspend fun importImage(source: String): String {
        try {
            return open(source).use { copyImage(it) }
        } catch (e: SecurityException) {
            throw PhotoException(PhotoFailure.ACCESS)
        } catch (e: FileNotFoundException) {
            throw PhotoException(if (isFull(e)) PhotoFailure.FULL else PhotoFailure.ACCESS)
        } catch (e: PhotoException) {
            throw e
        } catch (e: IOException) {
            throw PhotoException(if (isFull(e)) PhotoFailure.FULL else PhotoFailure.IO)
        } catch (e: IllegalArgumentException) {
            throw PhotoException(PhotoFailure.INVALID)
        }
    }

    internal suspend fun copyImage(stream: InputStream): String {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw PhotoException(if (context.noBackupFilesDir.usableSpace == 0L) PhotoFailure.FULL else PhotoFailure.IO)
        }
        val id = UUID.randomUUID()
        val part = File(directory, "$id.part")
        val final = File(directory, "$id.image")
        try {
            part.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (count == 0) throw IOException()
                    output.write(buffer, 0, count)
                }
                output.fd.sync()
            }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(part.path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0 || options.outMimeType == null) {
                throw PhotoException(PhotoFailure.INVALID)
            }
            options.inJustDecodeBounds = false
            options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 128).coerceAtLeast(1)
            val trial = BitmapFactory.decodeFile(part.path, options) ?: throw PhotoException(PhotoFailure.INVALID)
            trial.recycle()
            currentCoroutineContext().ensureActive()
            if (!part.renameTo(final)) throw IOException()
            return Uri.fromFile(final).toString()
        } finally {
            part.delete()
        }
    }

    private fun isFull(error: Throwable): Boolean = generateSequence(error) { it.cause }.any {
        (it is ErrnoException && it.errno == OsConstants.ENOSPC) || it.message?.contains("ENOSPC") == true
    }

    private companion object {
        val storedName = Regex("[a-f0-9-]{36}\\.(image|part)")
    }
}
