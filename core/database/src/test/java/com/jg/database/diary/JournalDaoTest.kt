package com.jg.database.diary

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.entity.JournalChildEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val FILE = "journal_dao_test"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class JournalDaoTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: DiaryDatabase
    private val dao get() = db.journalDao()
    private val childA = JournalChildEntity("a", "별이")
    private val childB = JournalChildEntity("b", "달이", "family")
    private val diary = DiaryEntity(
        date = "2024-02-29 12:00:00",
        content = "함께 눈사람을 만들었다",
        imagePath = "",
        createdAtMillis = 1796000000123L
    )

    @Before
    fun setup() = runTest {
        db = openDatabase()
        dao.addChild(childA)
        dao.addChild(childB)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(FILE)
    }

    private fun openDatabase() =
        DiaryDatabase.builder(context, FILE).allowMainThreadQueries().build()

    @Test
    fun oneOriginalAndTwoChildrenSurviveReopening() = runTest {
        val id = dao.saveEntry(diary, listOf("a", "b", "b"))
        val first = checkNotNull(dao.findEntry(id))
        val stable = checkNotNull(first.diary.stableId)
        assertEquals(stable, UUID.fromString(stable).toString())
        assertEquals(diary.copy(id = id, stableId = stable), first.diary)
        assertEquals(2, first.children.size)
        assertEquals(setOf(childA, childB), first.children.toSet())

        db.close()
        db = openDatabase()
        assertEquals(first, dao.observeEntries().first().single())
        assertEquals(setOf(childA, childB), dao.observeChildren().first().toSet())
        assertEquals(childA, dao.findChild("a"))
        assertNull(dao.findChild("missing"))
    }

    @Test
    fun emptyAndUnknownChildrenCannotLeaveAnOrphanDiary() = runTest {
        expectFailure<IllegalArgumentException> { dao.saveEntry(diary, emptyList()) }
        expectFailure<SQLiteConstraintException> { dao.saveEntry(diary, listOf("a", "missing")) }
        assertTrue(dao.observeEntries().first().isEmpty())
        assertEquals(0, linkCount())
    }

    @Test
    fun repeatedStableIdAndLegacyInsertCannotReplaceExistingLinks() = runTest {
        val newEntry = diary.copy(stableId = UUID.randomUUID().toString())
        val id = dao.saveEntry(newEntry, listOf("a", "b"))
        val before = dao.findEntry(id)
        expectFailure<SQLiteConstraintException> {
            dao.saveEntry(newEntry.copy(content = "중복"), listOf("b"))
        }
        expectFailure<SQLiteConstraintException> {
            db.diaryDao().insertDiary(diary.copy(id = id))
        }
        assertEquals(before, dao.observeEntries().first().single())
        assertEquals(2, linkCount())
    }

    @Test
    fun editAndChildReplacementRollBackTogetherOnInvalidChild() = runTest {
        val id = dao.saveEntry(diary, listOf("a"))
        val before = checkNotNull(dao.findEntry(id))
        expectFailure<SQLiteConstraintException> {
            dao.saveEntry(before.diary.copy(content = "수정"), listOf("b", "missing"))
        }
        assertEquals(before, dao.findEntry(id))
        assertEquals(1, linkCount())
    }

    @Test
    fun onlyOneConcurrentEditCanAdvanceTheSameRevision() = runTest {
        val id = dao.saveEntry(diary, listOf("a", "b"))
        val original = checkNotNull(dao.findEntry(id)).diary
        val results = listOf("a", "b").map { childId ->
            async(Dispatchers.IO) {
                runCatching {
                    dao.saveEntry(original.copy(content = childId), listOf(childId))
                    childId
                }
            }
        }.awaitAll()
        val winner = results.single { it.isSuccess }.getOrThrow()
        assertTrue(results.single { it.isFailure }.exceptionOrNull() is IllegalStateException)
        val current = checkNotNull(dao.findEntry(id))
        assertEquals(original.copy(content = winner, revision = 1), current.diary)
        assertEquals(winner, current.children.single().id)
        assertEquals(0, dao.removeEntry(id, original.revision))
        assertEquals(1, dao.removeEntry(id, current.diary.revision))
        assertEquals(0, linkCount())
        assertEquals(2, dao.observeChildren().first().size)
        expectFailure<IllegalStateException> { dao.saveEntry(current.diary, listOf("a")) }
        assertNull(dao.findEntry(id))
    }

    @Test
    fun hidingRemainsLocalAndIsNotUndoneByAnOpenEditor() = runTest {
        val shared = diary.copy(
            authorId = "writer", familyId = "family", syncState = "SHARED", remoteRevision = 12
        )
        val id = dao.saveEntry(shared, listOf("b"))
        val original = checkNotNull(dao.findEntry(id)).diary
        assertEquals(1, dao.setHidden(id, true))
        assertEquals(original.copy(hidden = true), dao.findEntry(id)?.diary)
        val edit = original.copy(content = "수정한 글", syncState = "EDIT_PENDING")
        assertEquals(id, dao.saveEntry(edit, listOf("b")))
        assertEquals(edit.copy(hidden = true, revision = 1), dao.findEntry(id)?.diary)
        assertEquals(1, dao.setHidden(id, false))
        assertEquals(edit.copy(revision = 1), dao.findEntry(id)?.diary)
    }

    @Test
    fun legacyPrivateEntryCanRemainUnclassifiedUntilTheUserChoosesAChild() = runTest {
        val old = diary.copy(id = 7, createdAtMillis = null)
        db.diaryDao().insertDiary(old)
        dao.saveEntry(old.copy(content = "수정"), emptyList())
        val unclassified = checkNotNull(dao.findEntry(7))
        assertEquals(old.copy(content = "수정", revision = 1), unclassified.diary)
        assertTrue(unclassified.children.isEmpty())
        expectFailure<IllegalArgumentException> {
            dao.saveEntry(unclassified.diary.copy(syncState = "SHARE_PENDING"), emptyList())
        }
        dao.saveEntry(unclassified.diary, listOf("b"))
        val classified = checkNotNull(dao.findEntry(7))
        expectFailure<IllegalArgumentException> { dao.saveEntry(classified.diary, emptyList()) }
        assertEquals(listOf(childB), dao.findEntry(7)?.children)
    }

    @Test
    fun deletingAChildOnlyRemovesThatLink() = runTest {
        val id = dao.saveEntry(diary, listOf("a", "b"))
        db.openHelper.writableDatabase.execSQL("DELETE FROM journal_child WHERE id = 'a'")
        assertEquals(listOf(childB), dao.findEntry(id)?.children)
        assertEquals(1, linkCount())
        assertNotNull(dao.findChild("b"))
    }

    private fun linkCount(): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM journal_child_link").use {
            check(it.moveToFirst())
            it.getInt(0)
        }

    private suspend inline fun <reified E : Throwable> expectFailure(block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("Expected ${E::class.simpleName}, got $error", error is E)
    }
}
