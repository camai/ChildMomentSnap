package com.jg.childmomentsnap

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jg.childmomentsnap.apps.MainActivity
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run after completing onboarding with a test profile. An unprepared device is skipped, not passed.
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
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            compose.waitUntil(30_000) { hasText("Moments") || hasText("엄마") }
            assumeTrue("Complete onboarding with a test profile before device QA", hasText("Moments"))
            compose.waitUntil(15_000) { database.exists() }
            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name GLOB 'cms_qa_reject_*'", null).use { cursor ->
                    assertEquals("Remove any stale QA trigger before testing", 0, cursor.count)
                }
                db.rawQuery("SELECT id FROM diary_table WHERE content LIKE 'CMS_DEVICE_FAILURE_%'", null).use { cursor ->
                    assertEquals("Remove only known stale QA fixtures before testing", 0, cursor.count)
                }
                fixtureId = db.insertOrThrow("diary_table", null, ContentValues().apply {
                    put("date", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
                    put("content", original)
                    put("image_path", "")
                    put("is_favorite", 1)
                })
            }
            val baseline = readStoredSnapshot(database, fixtureId!!)
            // A destination resume reloads the production feed after the fixture insert.
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("My", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("My", useUnmergedTree = true).performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("피드", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("피드", useUnmergedTree = true).performClick()
            waitForText("\"$original\"")
            compose.onNodeWithText("\"$original\"").performClick()
            waitForText("수정하기")
            compose.onNodeWithText("수정하기").performClick()
            compose.onNodeWithTag("diary_content").performTextReplacement(edited)
            closeSoftKeyboard()

            trigger = "cms_qa_reject_${fixtureId!!}"
            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("CREATE TRIGGER $trigger BEFORE UPDATE OF content ON diary_table " +
                    "WHEN OLD.id = ${fixtureId!!} BEGIN SELECT RAISE(ABORT, 'CMS_QA_EXPECTED_WRITE_FAILURE'); END")
            }
            compose.onNodeWithText("저장하기").performClick()
            waitForText("저장하지 못했어요. 입력한 내용을 확인하고 다시 시도해 주세요.")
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
            compose.onNodeWithText("저장하기").performClick()
            waitForText("수정하기")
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
                scenario.close()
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
        assertEquals(baseline.fields - "content", current.fields - "content")
        assertEquals(baseline.totalRows, current.totalRows)
    }
}
