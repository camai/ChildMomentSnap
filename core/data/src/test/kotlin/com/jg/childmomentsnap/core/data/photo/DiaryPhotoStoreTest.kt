package com.jg.childmomentsnap.core.data.photo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiaryPhotoStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folder = File(context.noBackupFilesDir, "diary-photos")
    private val picked = Uri.parse("content://test.picker/image/7")
    private val resolver = shadowOf(context.contentResolver)
    private val png = ByteArrayOutputStream().use {
        Bitmap.createBitmap(6, 5, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        it.toByteArray()
    }
    private fun open() = Room.databaseBuilder(context, DiaryDatabase::class.java, "photo-test")
        .allowMainThreadQueries().build()
    private var database = open()
    private var store = DiaryPhotoStore(context, database)
    private val dao get() = database.diaryDao()
    private fun diary(id: Long, path: String) = DiaryEntity(id, "2026-12-03 23:59:01", "첫 눈", path)

    @After fun close() {
        database.close()
        context.deleteDatabase("photo-test")
        folder.deleteRecursively()
    }

    @Test fun oneCopyReopensAfterPermissionLossAndLivesUntilLastDraftIsGone() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val path = picked.toString()
        dao.insertDiary(diary(1, path))
        dao.insertDiary(diary(2, path))
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO moment_draft_table(id,date,image_path,story,content,status,revision,attempt_count)" +
                " VALUES('d','2026-12-03',?,'그날','내 문장','WAITING',1,0)", arrayOf(path)
        )
        assertTrue(store.preserveExisting().isEmpty())
        val copy = dao.getDiaryById(1)!!.imagePath
        val file = File(Uri.parse(copy).path!!)
        assertTrue(copy.startsWith("file:"))
        assertEquals(folder.canonicalFile, file.canonicalFile.parentFile)
        assertEquals(listOf(copy), database.diaryPhotoDao().references())
        assertEquals(1, folder.listFiles()!!.size)
        database.close()
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        database = open()
        store = DiaryPhotoStore(context, database)
        assertTrue(store.preserveExisting().isEmpty())
        assertArrayEquals(png, file.readBytes())
        for (id in 1L..2L) {
            assertEquals(diary(id, copy), dao.getDiaryById(id))
            store.write("", copy) { dao.deleteDiary(diary(id, copy)) }
            assertTrue(file.exists())
        }
        store.write("", copy) { database.openHelper.writableDatabase.execSQL("DELETE FROM moment_draft_table") }
        assertFalse(file.exists())
    }

    @Test fun v3DraftAndSavedDiaryKeepTheSameBytesAcrossFolderMigration() = runBlocking {
        val root = File(context.filesDir, "moment_drafts").apply { mkdirs() }
        val photo = File(root, "bbbb0000-1111-2222-3333-444444444444.img").apply { writeBytes(png) }
        val path = Uri.fromFile(photo).toString()
        dao.insertDiary(diary(1, path))
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO moment_draft_table(id,date,image_path,story,content,status,revision,attempt_count,saved_diary_id)" +
                " VALUES('v3','2026-12-03',?,'아이 말','원래 문장','SAVED',5,2,1)", arrayOf(path)
        )
        assertTrue(store.preserveExisting().isEmpty())
        val copy = dao.getDiaryById(1)!!.imagePath
        assertEquals(listOf(copy), database.diaryPhotoDao().references())
        assertFalse(copy == path)
        assertArrayEquals(png, File(Uri.parse(copy).path!!).readBytes())
        assertArrayEquals(png, photo.readBytes())
    }

    @Test fun inaccessibleOldPhotoCanBeRelinkedWithoutDuplicatingDiaryOrOverwritingOthers() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        val path = picked.toString()
        dao.insertDiary(diary(1, path))
        dao.insertDiary(diary(2, path))
        dao.insertDiary(diary(3, ""))
        assertEquals(mapOf(PhotoFailure.ACCESS to 1), store.preserveExisting())
        assertEquals(diary(1, path), dao.getDiaryById(1))
        val camera = File(context.getExternalFilesDir(null), "captured_1.jpg")
        camera.writeBytes(png)
        store.write(Uri.fromFile(camera).toString(), path) { dao.updateDiary(diary(1, it)) }
        camera.delete()
        val file = File(Uri.parse(dao.getDiaryById(1)!!.imagePath).path!!)
        assertArrayEquals(png, file.readBytes())
        assertEquals(3, dao.getDiaryList("2026-12").size)
        assertEquals(diary(2, path), dao.getDiaryById(2))
        assertEquals(diary(3, ""), dao.getDiaryById(3))
    }

    @Test fun textEditReadsTheLatestLinkInsideThePhotoLock() = runBlocking(Dispatchers.IO) {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val original = picked.toString()
        dao.insertDiary(diary(1, original))
        val inProgress = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val copy = async {
            store.write(original) { preserved ->
                inProgress.complete(Unit)
                release.await()
                database.diaryPhotoDao().preserve(original, preserved)
                preserved
            }
        }
        inProgress.await()
        var readPath = false
        val edit = async(start = CoroutineStart.UNDISPATCHED) {
            store.write(original, original, currentPath = {
                readPath = true
                dao.getDiaryById(1)!!.imagePath
            }) { path ->
                dao.updateDiary(diary(1, path).copy(content = "본문 수정"))
            }
        }
        assertFalse(readPath)
        assertFalse(edit.isCompleted)
        release.complete(Unit)
        val stored = copy.await()
        edit.await()
        assertTrue(readPath)
        assertEquals(diary(1, stored).copy(content = "본문 수정"), dao.getDiaryById(1))
        store.removeAbandoned()
        assertArrayEquals(png, File(Uri.parse(stored).path!!).readBytes())
    }

    @Test fun corruptRevokedInterruptedAndOutOfSpaceKeepThePreviousLink() = runBlocking {
        val path = picked.toString()
        dao.insertDiary(diary(1, path))
        val cases = listOf<Pair<PhotoFailure, () -> InputStream>>(
            PhotoFailure.INVALID to { "no image".byteInputStream() },
            PhotoFailure.ACCESS to { throw FileNotFoundException() },
            PhotoFailure.FULL to { broken(IOException("ENOSPC")) },
            PhotoFailure.IO to { broken(IOException()) }
        )
        for ((reason, supplier) in cases) {
            resolver.registerInputStreamSupplier(picked) { supplier() }
            assertEquals(mapOf(reason to 1), store.preserveExisting())
            assertEquals(diary(1, path), dao.getDiaryById(1))
            assertTrue(folder.listFiles().isNullOrEmpty())
        }
        resolver.registerInputStreamSupplier(picked) { broken(CancellationException()) }
        assertTrue(runCatching { store.preserveExisting() }.exceptionOrNull() is CancellationException)
        assertTrue(folder.listFiles().isNullOrEmpty())
    }

    @Test fun abandonedCopyAndUncommittedReplacementAreRemovedWhileValidPhotoSurvives() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        store.write(picked.toString()) { dao.insertDiary(diary(1, it)) }
        val original = dao.getDiaryById(1)!!
        val abandoned = File(folder, "aaaa0000-1111-2222-3333-444444444444.part")
        abandoned.writeBytes(png)
        store.preserveExisting()
        assertFalse(abandoned.exists())
        val result = runCatching {
            store.write(picked.toString(), original.imagePath) { throw IOException() }
        }
        assertTrue(result.isFailure)
        assertEquals(original, dao.getDiaryById(1))
        assertEquals(1, folder.listFiles()!!.size)
        assertArrayEquals(png, folder.listFiles()!!.single().readBytes())
    }

    @Test fun textOnlyRequiresNoPhotoAndArbitraryFileAndNetworkReferencesAreRejected() = runBlocking {
        store.write("") { dao.insertDiary(diary(1, it)) }
        assertEquals("", dao.getDiaryById(1)!!.imagePath)
        for (source in listOf("file:///etc/passwd", "https://example.org/x", "file:///data/app/private")) {
            val error = runCatching { store.write(source) { error("not reached") } }.exceptionOrNull()
            assertEquals(PhotoFailure.ACCESS, (error as PhotoException).reason)
        }
    }

    private fun broken(error: Exception) = object : InputStream() {
        var first = true
        override fun read(): Int = throw error
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!first) throw error
            first = false
            b[off] = 42
            return 1
        }
    }
}
