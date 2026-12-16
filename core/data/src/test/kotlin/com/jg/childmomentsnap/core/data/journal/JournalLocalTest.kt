package com.jg.childmomentsnap.core.data.journal

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.photo.DiaryPhotoStore
import com.jg.childmomentsnap.core.data.photo.PhotoException
import com.jg.childmomentsnap.core.data.photo.PhotoFailure
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalInput
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.SyncState
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JournalLocalTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val resolver = shadowOf(context.contentResolver)
    private val folder = File(context.noBackupFilesDir, "diary-photos")
    private val picked = Uri.parse("content://journal.picker/selected")
    private val png = ByteArrayOutputStream().use {
        val bitmap = Bitmap.createBitmap(6, 5, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff029c88.toInt())
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        bitmap.recycle()
        it.toByteArray()
    }
    private val yesterday = LocalDate.now().minusDays(1)
    private val personal = FamilyState()
    private val family = FamilyState(
        configured = true, userId = "writer", familyId = "family", role = "guardian",
        children = listOf(JournalChild("a", "별이", "family"), JournalChild("b", "달이", "family")),
        online = true, scopeVersion = 3
    )

    private fun open() = Room.databaseBuilder(context, DiaryDatabase::class.java, "journal-local-test")
        .allowMainThreadQueries().build()
    private var database = open()
    private var local = JournalLocal(database, DiaryPhotoStore(context, database))
    private val dao get() = database.journalDao()

    private fun reopen() {
        database.close()
        database = open()
        local = JournalLocal(database, DiaryPhotoStore(context, database))
    }

    @After
    fun close() {
        database.close()
        context.deleteDatabase("journal-local-test")
        folder.deleteRecursively()
    }

    private fun file(entry: JournalMoment) = File(requireNotNull(Uri.parse(entry.photo).path))

    private suspend fun stored(entry: JournalMoment) =
        checkNotNull(dao.findEntry(requireNotNull(entry.localId))).asMoment()

    private fun familyInput(text: String, original: JournalMoment? = null) =
        JournalInput(yesterday, text, "", listOf("a", "b"), true, original)

    private suspend fun shared(text: String): JournalMoment {
        val pending = local.save(familyInput(text), family)
        local.acknowledge(pending, 1)
        return stored(pending)
    }

    @Test
    fun yesterdayCanHoldPhotoOnlyMemoOnlyAndBothAfterPermissionLossAndReopen() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val first = local.addChild("  별이  ")
        val second = local.addChild("달이")
        val children = listOf(first, second)
        val before = System.currentTimeMillis()
        val inputs = listOf(
            JournalInput(yesterday, "", picked.toString(), children, false),
            JournalInput(yesterday, "어제 한 말", "", listOf(first), false),
            JournalInput(yesterday, "함께 걷던 날", picked.toString(), listOf(second), false)
        )
        inputs.forEach { local.save(it, personal) }
        val after = System.currentTimeMillis()

        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        reopen()
        assertTrue(local.prepare().isEmpty())
        val snapshot = local.content.first()
        assertEquals(setOf("별이", "달이"), snapshot.children.map { it.nickname }.toSet())
        assertEquals(3, snapshot.entries.size)
        for (input in inputs) {
            val entry = snapshot.entries.single { it.stableId == input.id }
            assertEquals(yesterday, entry.date)
            assertTrue(requireNotNull(entry.createdAtMillis) in before..after)
            assertEquals(input.text, entry.text)
            assertEquals(input.childIds.toSet(), entry.children.map { it.id }.toSet())
            assertEquals(SyncState.PRIVATE, entry.sync)
            assertNull(entry.authorId)
            assertNull(entry.familyId)
            if (input.photo.isEmpty()) {
                assertEquals("", entry.photo)
            } else {
                assertNotEquals(input.photo, entry.photo)
                assertArrayEquals(png, file(entry).readBytes())
            }
        }
        assertEquals(2, folder.listFiles()!!.size)
    }

    @Test
    fun failedPhotoReplacementKeepsOriginalThenRelinkingRepairsTheSameLegacyRow() = runBlocking {
        val expired = Uri.parse("content://journal.picker/expired")
        resolver.registerInputStreamSupplier(expired) { throw SecurityException() }
        val original = DiaryEntity(
            7, "2024-02-29 23:59:59", "원래 글", expired.toString(), "CUSTOM", "background",
            isFavorite = true, location = "놀이터", emotion = "JOY,UNKNOWN"
        )
        database.diaryDao().insertDiary(original)
        assertEquals(mapOf(PhotoFailure.ACCESS to 1), local.prepare())
        val old = local.content.first().entries.single()
        val input = JournalInput(old.date, "다시 쓴 글", picked.toString(), emptyList(), false, old)
        resolver.registerInputStreamSupplier(picked) { "broken".byteInputStream() }
        assertEquals(PhotoFailure.INVALID, expect<PhotoException> { local.save(input, personal) }.reason)
        assertEquals(original, database.diaryDao().getDiaryById(7))
        assertTrue(folder.listFiles().isNullOrEmpty())

        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val saved = local.save(input, personal)
        reopen()
        assertEquals(saved, local.content.first().entries.single())
        assertNull(saved.createdAtMillis)
        assertArrayEquals(png, file(saved).readBytes())
        assertEquals(
            original.copy(content = input.text, imagePath = saved.photo, stableId = input.id, revision = 1),
            database.diaryDao().getDiaryById(7)
        )
        local.remove(saved)
        assertFalse(file(saved).exists())
        assertTrue(local.content.first().entries.isEmpty())
    }

    @Test
    fun choosingTheSameExpiredUriReimportsItWhileTextOnlyKeepsTheLink() = runBlocking {
        val path = picked.toString()
        val legacy = DiaryEntity(7, "2024-02-29 09:30:00", "원문", path)
        database.diaryDao().insertDiary(legacy)
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        assertEquals(mapOf(PhotoFailure.ACCESS to 1), local.prepare())
        val old = local.content.first().entries.single()
        val memo = JournalInput(old.date, "본문만 수정", path, emptyList(), false, old)
        val edited = local.save(memo, personal)
        assertEquals(path, edited.photo)
        val relink = memo.copy(original = edited, photoReselected = true)
        assertEquals(PhotoFailure.ACCESS, expect<PhotoException> { local.save(relink, personal) }.reason)
        assertEquals(edited, stored(edited))

        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val linked = local.save(relink, personal)
        assertNotEquals(path, linked.photo)
        assertEquals(old.localId, linked.localId)
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        reopen()
        assertTrue(local.prepare().isEmpty())
        assertEquals(linked, local.content.first().entries.single())
        assertArrayEquals(png, file(linked).readBytes())
    }

    @Test
    fun editorOpenedBeforePhotoPreservationKeepsTheLatestCopyWhenEditingText() = runBlocking {
        database.diaryDao().insertDiary(DiaryEntity(8, "2024-02-29", "원문", picked.toString()))
        val old = local.content.first().entries.single()
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        assertTrue(local.prepare().isEmpty())
        val preserved = stored(old)
        assertNotEquals(old.photo, preserved.photo)
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        val edited = local.save(JournalInput(old.date, "수정", old.photo, emptyList(), false, old), personal)
        assertEquals(preserved.photo, edited.photo)
        reopen()
        assertTrue(local.prepare().isEmpty())
        assertEquals(edited, local.content.first().entries.single())
        assertArrayEquals(png, file(edited).readBytes())
    }

    @Test
    fun legacyWallClockOrdersTheSameDayWithoutInventingAnInstantOrChangingTheRawDate() = runBlocking {
        val rows = listOf(
            DiaryEntity(1, "2024-02-29 09:37:20", "아침", ""),
            DiaryEntity(2, "2024-02-29 15:00:01", "오후", ""),
            DiaryEntity(3, "2024-02-29", "시각 없음", ""),
            DiaryEntity(4, "2024-02-29 24:00:00", "잘못된 시각", "")
        )
        for (row in rows) database.diaryDao().insertDiary(row)
        val entries = combineJournal(local.content.first(), FamilyData(personal)).entries
        assertEquals(listOf(2L, 1L, 3L, 4L), entries.map { it.localId })
        assertEquals(listOf(LocalTime.of(15, 0, 1), LocalTime.of(9, 37, 20), null, null),
            entries.map { it.legacyTime })
        assertTrue(entries.all { it.createdAtMillis == null })
        for (row in rows) assertEquals(row, database.diaryDao().getDiaryById(row.id))
        val morning = entries[1]
        val changed = local.save(
            JournalInput(morning.date.plusDays(1), morning.text, "", emptyList(), false, morning), personal
        )
        assertEquals(morning.legacyTime, changed.legacyTime)
        assertNull(changed.createdAtMillis)
        assertEquals("2024-03-01 09:37:20", database.diaryDao().getDiaryById(1)!!.date)
    }

    @Test
    fun invalidDateIsRetainedUntilTheUserSelectsARealDate() = runBlocking {
        val old = DiaryEntity(8, "날짜 모름", "옛 기록", "")
        database.diaryDao().insertDiary(old)
        val snapshot = local.content.first()
        assertTrue(snapshot.entries.isEmpty())
        val undated = snapshot.unrecognizedDates.single()
        assertEquals("옛 기록", undated.text)
        assertEquals(old, database.diaryDao().getDiaryById(8))
        val fixed = local.save(JournalInput(yesterday, old.content, "", emptyList(), false, undated), personal)
        assertEquals(yesterday, fixed.date)
        assertNull(fixed.createdAtMillis)
        assertNull(fixed.legacyTime)
        assertTrue(local.content.first().unrecognizedDates.isEmpty())
        assertEquals(fixed, local.content.first().entries.single())
    }

    @Test
    fun duplicateTapAndCompetingEditsProduceOneOriginalWithNoAbandonedFile() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val child = local.addChild("하나")
        val input = JournalInput(yesterday, "처음", picked.toString(), listOf(child), false)
        val taps = List(2) {
            async(Dispatchers.IO) { runCatching { local.save(input, personal) } }
        }.awaitAll()
        val old = taps.single { it.isSuccess }.getOrThrow()
        assertTrue(taps.single { it.isFailure }.exceptionOrNull() is SQLiteConstraintException)
        assertEquals(1, folder.listFiles()!!.size)
        assertEquals(old, local.content.first().entries.single())

        val edits = listOf("먼저 저장", "나중에 저장").map { text ->
            async(Dispatchers.IO) {
                runCatching { local.save(input.copy(text = text, photo = old.photo, original = old), personal) }
            }
        }.awaitAll()
        val updated = edits.single { it.isSuccess }.getOrThrow()
        assertTrue(edits.single { it.isFailure }.exceptionOrNull() is IllegalStateException)
        assertEquals(old.revision + 1, updated.revision)
        assertEquals(old.createdAtMillis, updated.createdAtMillis)
        expect<IllegalStateException> { local.remove(old) }
        assertEquals(updated, local.content.first().entries.single())
        assertArrayEquals(png, file(updated).readBytes())
        local.remove(updated)
        expect<IllegalStateException> { local.save(input.copy(original = updated), personal) }
        assertFalse(file(updated).exists())
        assertTrue(local.content.first().entries.isEmpty())
    }

    private fun insertLegacyDraft() {
        database.openHelper.writableDatabase.execSQL(
            """
            INSERT INTO moment_draft_table
              (id, date, image_path, story, content, suggestion, status, revision, attempt_count, run_token)
            VALUES ('draft', '2024-02-29 16:00:00', ?, '확인한 문장', '내가 수정한 원문', '기존 제안',
                    'ANALYZING', 6, 2, 'old-attempt')
            """.trimIndent(), arrayOf(picked.toString())
        )
    }

    @Test
    fun restoredDraftKeepsTranscriptSuggestionAndPhotoAndCanOnlyBeSavedOnce() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        insertLegacyDraft()
        assertTrue(local.prepare().isEmpty())
        reopen()
        val draft = local.content.first().drafts.single()
        assertEquals("확인한 문장", draft.transcript)
        assertEquals("내가 수정한 원문", draft.text)
        assertEquals("기존 제안", draft.suggestion)
        assertEquals(LocalDate.of(2024, 2, 29), draft.date)
        val input = JournalInput(
            requireNotNull(draft.date), draft.text, draft.photo, listOf(local.addChild("하나")), false,
            draftId = draft.id
        )
        expect<IllegalStateException> { local.save(input.copy(draftId = "missing"), personal) }
        assertTrue(local.content.first().entries.isEmpty())
        assertEquals(draft, local.content.first().drafts.single())
        val saved = local.save(input, personal)
        expect<IllegalStateException> { local.save(input.copy(id = UUID.randomUUID().toString()), personal) }
        reopen()
        val snapshot = local.content.first()
        assertTrue(snapshot.drafts.isEmpty())
        assertEquals(saved, snapshot.entries.single())
        assertEquals(draft.photo, saved.photo)
        assertArrayEquals(png, file(saved).readBytes())
        database.openHelper.readableDatabase.query(
            "SELECT saved_diary_id, status, run_token, revision, attempt_count FROM moment_draft_table"
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals(saved.localId, it.getLong(0))
            assertEquals("SAVED", it.getString(1))
            assertTrue(it.isNull(2))
            assertEquals(6, it.getInt(3))
            assertEquals(2, it.getInt(4))
        }
    }

    @Test
    fun draftOpenedBeforePreservationSavesTheSingleCopyAfterPermissionLoss() = runBlocking {
        insertLegacyDraft()
        val draft = local.content.first().drafts.single()
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        assertTrue(local.prepare().isEmpty())
        val copy = checkNotNull(dao.unsavedDraftPhoto(draft.id))
        assertNotEquals(draft.photo, copy)
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        val saved = local.save(JournalInput(
            requireNotNull(draft.date), "다시 쓴 본문", draft.photo, listOf(local.addChild("하나")), false,
            draftId = draft.id, draftOriginalPhoto = draft.photo
        ), personal)
        assertEquals(copy, saved.photo)
        assertNull(dao.unsavedDraftPhoto(draft.id))
        reopen()
        assertTrue(local.prepare().isEmpty())
        assertEquals(saved, local.content.first().entries.single())
        assertArrayEquals(png, file(saved).readBytes())
        assertEquals(1, folder.listFiles()!!.size)
    }

    @Test
    fun reselectingTheOriginalDraftUriRequiresACopyAndLeavesTheDraftUntilSuccess() = runBlocking {
        insertLegacyDraft()
        val draft = local.content.first().drafts.single()
        val input = JournalInput(
            requireNotNull(draft.date), draft.text, draft.photo, listOf(local.addChild("하나")), false,
            draftId = draft.id, draftOriginalPhoto = draft.photo, photoReselected = true
        )
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        assertEquals(PhotoFailure.ACCESS, expect<PhotoException> { local.save(input, personal) }.reason)
        assertEquals(draft, local.content.first().drafts.single())
        assertTrue(local.content.first().entries.isEmpty())
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val saved = local.save(input, personal)
        assertNotEquals(draft.photo, saved.photo)
        resolver.registerInputStreamSupplier(picked) { throw SecurityException() }
        reopen()
        assertTrue(local.prepare().isEmpty())
        assertEquals(listOf(saved.photo), database.diaryPhotoDao().references())
        assertArrayEquals(png, file(local.content.first().entries.single()).readBytes())
        assertTrue(local.content.first().drafts.isEmpty())
    }

    @Test
    fun choosingADifferentPhotoKeepsTheOriginalDraftCopy() = runBlocking {
        insertLegacyDraft()
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        assertTrue(local.prepare().isEmpty())
        val draft = local.content.first().drafts.single()
        val replacement = Uri.parse("content://journal.picker/replacement")
        resolver.registerInputStreamSupplier(replacement) { png.inputStream() }
        val input = JournalInput(
            requireNotNull(draft.date), draft.text, replacement.toString(), listOf(local.addChild("하나")), false,
            draftId = draft.id, draftOriginalPhoto = draft.photo
        )
        val saved = local.save(input, personal)
        assertNotEquals(draft.photo, saved.photo)
        reopen()
        assertTrue(local.prepare().isEmpty())
        assertEquals(setOf(saved.photo, draft.photo), database.diaryPhotoDao().references().toSet())
        assertArrayEquals(png, File(requireNotNull(Uri.parse(draft.photo).path)).readBytes())
    }

    @Test
    fun invalidNicknamesEmptyEntriesCrossScopeChildrenAndNonAuthorsCannotWrite() = runBlocking {
        val personalChild = local.addChild("별이")
        val duplicate = expect<ServiceError> { local.addChild("  별이 ") }
        assertEquals("duplicate_nickname", duplicate.code)
        expect<IllegalArgumentException> { local.addChild(" ") }
        expect<IllegalArgumentException> { local.addChild("가".repeat(41)) }
        val input = familyInput("공유 기록")
        expect<IllegalArgumentException> { local.save(input.copy(text = "   "), family) }
        expect<IllegalArgumentException> { local.save(input.copy(childIds = emptyList()), family) }
        expect<IllegalArgumentException> { local.save(input.copy(childIds = listOf(personalChild)), family) }
        expect<IllegalStateException> { local.save(input, family.copy(role = "viewer")) }
        expect<IllegalStateException> { local.save(input, personal) }
        val saved = local.save(input, family)
        expect<IllegalArgumentException> { local.save(input.copy(shared = false), family) }
        val edit = input.copy(original = saved, text = "다른 보호자의 수정")
        expect<IllegalStateException> { local.save(edit, family.copy(userId = "other")) }
        expect<IllegalStateException> { local.save(edit, family.copy(familyId = "other")) }
        expect<IllegalStateException> { local.save(edit.copy(original = saved.copy(canEdit = false)), family) }
        assertEquals(saved, local.content.first().entries.single())
        assertEquals(personalChild, local.content.first().children.single().id)
    }

    @Test
    fun offlineEditPrivateTransitionAndDeletionWaitForMatchingAcknowledgement() = runBlocking {
        val personalChild = local.addChild("내 아이")
        val offline = family.copy(online = false)
        val pending = local.save(familyInput("첫 공유"), offline)
        assertEquals(SyncState.SHARE_PENDING, pending.sync)
        assertNull(pending.remoteRevision)
        reopen()
        local.reconcile(offline, emptyList())
        assertEquals(pending, local.content.first().entries.single())
        local.acknowledge(pending, 3)
        val original = stored(pending)
        assertEquals(SyncState.SHARED, original.sync)
        assertEquals(3L, original.remoteRevision)
        val edit = local.save(familyInput("오프라인 수정", original), offline)
        assertEquals(SyncState.EDIT_PENDING, edit.sync)
        assertEquals(3L, edit.remoteRevision)
        expect<IllegalStateException> { local.acknowledge(pending, 4) }
        assertEquals(edit, stored(edit))
        local.acknowledge(edit, 4)
        val newest = stored(edit)
        val privatePending = local.save(
            JournalInput(yesterday, newest.text, "", listOf(personalChild), false, newest), offline
        )
        assertEquals(SyncState.PRIVATE_PENDING, privatePending.sync)
        assertEquals(4L, privatePending.remoteRevision)
        local.acknowledge(privatePending, 5)
        val privateCopy = stored(privatePending)
        assertEquals(SyncState.PRIVATE, privateCopy.sync)
        assertNotEquals(original.stableId, privateCopy.stableId)
        assertNull(privateCopy.remoteRevision)
        assertEquals(family.userId, privateCopy.authorId)
        assertNull(privateCopy.familyId)
        assertEquals(personalChild, privateCopy.children.single().id)

        val extra = shared("삭제 대상")
        val deletion = local.save(familyInput(extra.text, extra), offline, deleting = true)
        assertEquals(SyncState.DELETE_PENDING, deletion.sync)
        assertFalse(deletion.canEdit)
        assertEquals(deletion, stored(extra))
        local.acknowledge(deletion, 2)
        assertNull(dao.findEntry(requireNotNull(extra.localId)))
        assertEquals(privateCopy, local.content.first().entries.single())
    }

    @Test
    fun revocationDropsSharedCopiesAndKeepsOnlyUnpublishedChangesPrivate() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val posted = local.save(familyInput("게시된 원문").copy(photo = picked.toString()), family)
        local.acknowledge(posted, 1)
        val new = local.save(familyInput("아직 보내지 않은 글").copy(photo = picked.toString()), family)
        val edited = local.save(familyInput("내 수정본", shared("기존 공유 글")), family)
        val deleting = local.save(familyInput("삭제 요청", shared("삭제 대상")), family, deleting = true)
        local.reconcile(family.copy(online = false), emptyList())
        assertEquals(4, local.content.first().entries.size)

        local.reconcile(family.copy(role = null, familyId = null, children = emptyList()), emptyList())
        reopen()
        val retained = local.content.first().entries
        assertEquals(setOf(new.text, edited.text), retained.map { it.text }.toSet())
        assertTrue(retained.all {
            it.sync == SyncState.PRIVATE && it.familyId == null && it.authorId == family.userId &&
                it.remoteRevision == null && it.children.isEmpty() && it.stableId !in setOf(new.stableId, edited.stableId)
        })
        assertNull(dao.findEntry(requireNotNull(deleting.localId)))
        assertTrue(dao.observeChildren().first().isEmpty())
        assertFalse(file(posted).exists())
        assertArrayEquals(png, file(retained.single { it.localId == new.localId }).readBytes())
    }

    @Test
    fun remoteTextEditRetainsTheOriginalInsteadOfUploadingARecompressedImage() = runBlocking {
        resolver.registerInputStreamSupplier(picked) { png.inputStream() }
        val pending = local.save(familyInput("처음 사진").copy(photo = picked.toString()), family)
        local.acknowledge(pending, 1)
        val original = stored(pending)
        val path = requireNotNull(original.serverPhoto)
        assertTrue(path.endsWith("/${pending.mutationId}/photo.jpg"))
        val next = original.copy(localId = null, text = "본문만 바뀜", date = yesterday.minusDays(1),
            photo = "family:$path", remoteRevision = 2, children = family.children.drop(1))
        local.reconcile(family, listOf(next)) { error("Original bytes should be reused") }
        val adopted = stored(original)
        assertEquals(original.localId, adopted.localId)
        assertEquals(original.photo, adopted.photo)
        assertEquals(next.date, adopted.date)
        assertEquals(next.children, adopted.children)
        assertArrayEquals(png, file(adopted).readBytes())
        val pendingAgain = local.save(JournalInput(adopted.date, "글만 또 수정", adopted.photo,
            listOf("b"), true, adopted), family)
        assertEquals(path, pendingAgain.serverPhoto)
        assertNotEquals(pending.mutationId, pendingAgain.mutationId)
        local.acknowledge(pendingAgain, 3)
        val changed = next.copy(photo = "family:other", serverPhoto = "other", remoteRevision = 4)
        expect<PhotoException> { local.reconcile(family, listOf(changed)) { "invalid".toByteArray() } }
        assertArrayEquals(png, file(stored(original)).readBytes())
        local.reconcile(family, listOf(changed)) { png }
        assertEquals("other", stored(original).serverPhoto)
        assertNotEquals(original.photo, stored(original).photo)
        assertFalse(file(original).exists())
        assertEquals(1, folder.listFiles()!!.size)
    }

    @Test
    fun lostResponseIsOnlyAcknowledgedIfPhotoAndChildrenMatch() = runBlocking {
        val initial = local.save(familyInput("답이 끊김"), family)
        val uncertain = local.markSending(initial)
        val wrong = uncertain.copy(localId = null, children = family.children.take(1), remoteRevision = 1,
            sync = SyncState.SHARED, mutationId = null)
        local.reconcile(family, listOf(wrong))
        assertEquals(SyncState.SHARE_UNCERTAIN, stored(initial).sync)
        local.reconcile(family, listOf(wrong.copy(children = family.children, serverPhoto = "unexpected")))
        assertEquals(SyncState.SHARE_UNCERTAIN, stored(initial).sync)
        local.reconcile(family, listOf(wrong.copy(children = family.children)))
        assertEquals(SyncState.SHARED, stored(initial).sync)
        assertNull(stored(initial).mutationId)
    }

    private inline fun <reified E : Throwable> expect(block: () -> Unit): E {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("Expected ${E::class.simpleName}, got $error", error is E)
        return error as E
    }
}
