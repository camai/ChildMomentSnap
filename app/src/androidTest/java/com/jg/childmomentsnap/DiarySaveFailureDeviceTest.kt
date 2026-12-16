package com.jg.childmomentsnap

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jg.childmomentsnap.apps.MainActivity
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Use an isolated test profile. No onboarding, gallery or family login is needed.
 * The real UI and Room write path use a temporary trigger limited to this test's own row.
 */
@RunWith(AndroidJUnit4::class)
class DiarySaveFailureDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun failedWriteKeepsDraftAndRetryUpdatesOnlyTheExistingRecord() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = context.getDatabasePath("diary_db")
        val original = "CMS_DEVICE_FAILURE_${System.currentTimeMillis()}"
        val edited = "${original}_RETRIED"
        var fixtureId: Long? = null
        var trigger: String? = null
        val store = DiaryDatabase.getInstance(context)
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            runBlocking {
                val dao = store.diaryDao()
                val today = date.take(10)
                check(dao.getDiaryList(today).none { it.content.startsWith("CMS_DEVICE_FAILURE_") })
                dao.insertDiary(DiaryEntity(date = date, content = original, imagePath = "", isFavorite = true,
                    createdAtMillis = System.currentTimeMillis()))
                fixtureId = dao.getDiaryList(today).single { it.content == original }.id
            }
            val baseline = readStoredSnapshot(database, requireNotNull(fixtureId))
            scenario = ActivityScenario.launch(MainActivity::class.java)
            waitForText(original)
            compose.onNodeWithText(original).performScrollTo().performClick()
            waitForText("수정하기")
            compose.onNodeWithText("수정하기").performScrollTo().performClick()
            compose.onNodeWithTag("diary_content").performScrollTo().performTextReplacement(edited)
            closeSoftKeyboard()

            trigger = "cms_qa_reject_${fixtureId!!}"
            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("CREATE TRIGGER $trigger BEFORE UPDATE OF content ON diary_table " +
                    "WHEN OLD.id = ${fixtureId!!} BEGIN SELECT RAISE(ABORT, 'CMS_QA_EXPECTED_WRITE_FAILURE'); END")
            }
            compose.onNodeWithTag("save_diary").performClick()
            waitForText("저장하거나 불러오지 못했어요. 다시 시도해 주세요.")
            compose.onNodeWithText("일기 수정").assertIsDisplayed()
            compose.onNodeWithTag("diary_content").assertTextContains(edited)
            assertStoredRecord(database, fixtureId!!, original, baseline)
            File(context.cacheDir, "cms-qa-save-failure.png").outputStream().use { output ->
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output)
            }

            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("DROP TRIGGER $trigger")
            }
            trigger = null
            compose.onNodeWithTag("save_diary").performClick()
            waitForText("Moments")
            waitForText(edited)
            compose.onNodeWithText(edited).assertIsDisplayed()
            assertStoredRecord(database, fixtureId!!, edited, baseline)
            println("CMS_QA_REAL_WRITE_FAILURE_AND_RETRY_PASSED")
        } finally {
            // Never clear app data or touch records that this test did not create.
            try {
                if (fixtureId != null) {
                    SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                        try {
                            trigger?.let { db.execSQL("DROP TRIGGER IF EXISTS $it") }
                        } finally {
                            db.delete("diary_table", "id = ?", arrayOf(fixtureId.toString()))
                        }
                    }
                }
            } finally {
                scenario?.close()
            }
        }
    }

    private fun hasText(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitForText(text: String) = compose.waitUntil(15_000) { hasText(text) }

    private data class StoredSnapshot(val fields: Map<String, String?>, val totalRows: Int)

    private fun readStoredSnapshot(database: File, id: Long): StoredSnapshot =
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val fields = db.rawQuery("SELECT * FROM diary_table WHERE id = ?", arrayOf(id.toString())).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.columnNames.associateWith { name -> cursor.getString(cursor.getColumnIndexOrThrow(name)) }
            }
            val count = db.rawQuery("SELECT COUNT(*) FROM diary_table", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getInt(0)
            }
            StoredSnapshot(fields, count)
        }

    private fun assertStoredRecord(database: File, id: Long, content: String, baseline: StoredSnapshot) {
        val current = readStoredSnapshot(database, id)
        assertEquals(content, current.fields["content"])
        if (content == baseline.fields["content"]) {
            assertEquals(baseline.fields, current.fields)
        } else {
            val changed = setOf("content", "stable_id", "revision")
            assertEquals(baseline.fields - changed, current.fields - changed)
            assertEquals("1", current.fields["revision"])
            assertTrue(!current.fields["stable_id"].isNullOrBlank())
        }
        assertEquals(baseline.totalRows, current.totalRows)
    }
}
