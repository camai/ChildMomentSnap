package com.jg.childmomentsnap

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.robolectric.Shadows.shadowOf
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.jg.childmomentsnap.apps.MainActivity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 실제 시작 Activity와 Hilt, Room을 사용한다. 기기 설치·인증·사진 선택기 검사는 별도로 한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ko-rKR-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MomentsAppTest {
    @org.junit.After fun releaseFixture() = releaseDiaryFixture()

    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun awaitText(text: String) {
        try {
            ui.waitUntil(8_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: ComposeTimeoutException) {
            capture("stalled")
            throw AssertionError("Missing $text " + ui.onRoot().printToString(), failure)
        }
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        ui.runOnIdle {
            val view = ui.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val dir = File("build/reports/moments").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.recycle()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "ko-rKR-w390dp-h844dp-xhdpi")
    fun pickPhotoTagTwoChildrenAndRetryFailedRoomUpdateWithoutLosingTheOriginal() {
        awaitText("내 기기에서 시작하기")
        ui.onNodeWithTag("child_name").performTextInput("별이")
        ui.onNodeWithText("내 기기에서 시작하기").performScrollTo().performClick()
        awaitText("한 줄만 쓰기")
        val today = LocalDate.now()
        val chosen = if (today.dayOfWeek == DayOfWeek.SUNDAY) today else today.minusDays(1)
        val label = chosen.format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN))
        ui.onNodeWithContentDescription(label).performClick()
        ui.onNodeWithContentDescription("기록하기").performClick()
        awaitText("AI 초안")
        ui.onNodeWithText("${chosen.year}년 $label").assertExists()

        val fake = Uri.parse("content://cms.test/photo")
        val image = ByteArrayOutputStream().use { stream ->
            val pixels = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
            pixels.eraseColor(0xff327576.toInt())
            check(pixels.compress(Bitmap.CompressFormat.PNG, 100, stream))
            pixels.recycle()
            stream.toByteArray()
        }
        val resolver = shadowOf(ui.activity.contentResolver)
        resolver.registerInputStreamSupplier(fake) { image.inputStream() }
        ui.onNodeWithText("사진 선택").performClick()
        ui.runOnUiThread {
            val activity = shadowOf(ui.activity)
            val request = requireNotNull(activity.nextStartedActivityForResult)
            activity.receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(fake))
        }
        awaitText("사진 바꾸기")
        ui.onNodeWithText("+ 아이 추가").performScrollTo().performClick()
        ui.onNodeWithTag("additional_nickname").performScrollTo().performTextInput("달이")
        ui.onNodeWithText("추가").performScrollTo().performClick()
        awaitText("달이")
        ui.onNodeWithText("달이").assertIsSelected()
        ui.onNodeWithText("별이").assertIsSelected()
        ui.onNodeWithTag("save_diary").assertIsEnabled().performClick()
        awaitText("Moments")
        val store = DiaryDatabase.getInstance(ui.activity)
        val row = runBlocking { store.diaryDao().getDiaryList(chosen.toString()).single() }
        assertEquals("", row.content)
        assertEquals(2, runBlocking { store.journalDao().findEntry(row.id)?.children?.size })
        resolver.registerInputStreamSupplier(fake) { throw SecurityException() }
        val saved = File(requireNotNull(Uri.parse(row.imagePath).path))
        assertTrue(saved.readBytes().contentEquals(image))
        ui.onNodeWithContentDescription("일기 사진").performScrollTo().performClick()
        awaitText("수정하기")
        ui.onNodeWithText("수정하기").performScrollTo().performClick()
        val text = "두 아이가 함께 그린 바다"
        ui.onNodeWithTag("diary_content").performScrollTo().performTextReplacement(text)
        // Only the synthetic row in this Robolectric database rejects an update.
        val db = store.openHelper.writableDatabase
        db.execSQL("CREATE TRIGGER fail_one BEFORE UPDATE OF content ON diary_table " +
            "WHEN OLD.id = ${row.id} BEGIN SELECT RAISE(ABORT, 'expected_failure'); END")
        try {
            ui.onNodeWithTag("save_diary").performClick()
            awaitText("저장하거나 불러오지 못했어요. 다시 시도해 주세요.")
            ui.onNodeWithTag("diary_content").assertTextContains(text)
            assertEquals(row, runBlocking { store.diaryDao().getDiaryById(row.id) })
            assertTrue(saved.readBytes().contentEquals(image))
        } finally {
            db.execSQL("DROP TRIGGER fail_one")
        }
        ui.onNodeWithTag("save_diary").performClick()
        awaitText("Moments")
        awaitText(text)
        val updated = runBlocking { store.diaryDao().getDiaryList(chosen.toString()).single() }
        assertEquals(row.copy(content = text, revision = row.revision + 1), updated)
        assertTrue(saved.readBytes().contentEquals(image))
        ui.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        capture("two-children")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ko-rKR-w1100dp-h900dp-land-mdpi")
    fun hidingAnOpenAlbumEntryAlsoRemovesItsWideDetailButKeepsTheOriginal() {
        awaitText("내 기기에서 시작하기")
        ui.onNodeWithTag("child_name").performTextInput("소리")
        ui.onNodeWithText("내 기기에서 시작하기").performScrollTo().performClick()
        awaitText("한 줄만 쓰기")
        ui.onNodeWithText("한 줄만 쓰기").performScrollTo().performClick()
        val story = "고양이를 처음 만난 날"
        ui.onNodeWithTag("diary_content").performTextInput(story)
        ui.onNodeWithTag("save_diary").performClick()
        awaitText("Moments")
        awaitText(story)
        ui.onNodeWithText("돌아보기").performClick()
        awaitText("사진 달력")
        ui.onAllNodesWithText(story).onFirst().performScrollTo().performClick()
        awaitText("수정하기")
        val hide = hasContentDescription("내 돌아보기에서 빼기", substring = true)
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hide)
        ui.onNode(hide).performClick()
        awaitText("다시 표시하기")
        ui.onNodeWithText(story).assertDoesNotExist()
        ui.onNodeWithText("수정하기").assertDoesNotExist()
        ui.onNodeWithText("일기").performClick()
        awaitText(story)
    }

    @Test fun startWriteReopenEditVisitAlbumAndDeleteThroughNormalNavigation() {
        awaitText("내 기기에서 시작하기")
        capture("welcome")
        ui.onNodeWithTag("child_name").performTextInput("하루")
        ui.onNodeWithText("내 기기에서 시작하기").performScrollTo().performClick()
        awaitText("한 줄만 쓰기")
        ui.onNodeWithText("한 줄만 쓰기").performScrollTo().performClick()
        val original = "작은 눈오리를 동생에게 건넸다"
        val edited = "작은 건 동생 거야"
        ui.onNodeWithTag("diary_content").performScrollTo().performTextInput(original)
        ui.onNodeWithTag("save_diary").assertIsEnabled().performClick()
        awaitText("Moments")
        awaitText(original)
        val store = DiaryDatabase.getInstance(ui.activity)
        val row = runBlocking { store.diaryDao().getDiaryList(LocalDate.now().toString()).single() }
        assertEquals(original, row.content)
        assertNotNull(row.createdAtMillis)
        assertEquals("PRIVATE", row.syncState)
        assertEquals("하루", runBlocking { store.journalDao().findEntry(row.id)?.children?.single()?.nickname })
        capture("diary")
        ui.onNodeWithText(original).performClick()
        ui.onNodeWithText("수정하기").performScrollTo().performClick()
        ui.onNodeWithTag("diary_content").performScrollTo().performTextReplacement(edited)
        ui.onNodeWithTag("save_diary").performClick()
        awaitText("Moments")
        awaitText(edited)
        ui.onNodeWithText("돌아보기").performClick()
        awaitText("사진 달력")
        ui.onAllNodesWithText(edited).onFirst().performScrollTo().performClick()
        ui.onNodeWithText("삭제하기").performScrollTo().performClick()
        ui.onNodeWithText("취소").assertIsDisplayed().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithText("삭제").assertDoesNotExist()
        assertEquals(edited, runBlocking { store.diaryDao().getDiaryById(row.id)?.content })
        ui.onNodeWithText("삭제하기").performClick()
        ui.onNodeWithText("삭제").assertIsDisplayed().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText("일기")
        assertEquals(null, runBlocking { store.diaryDao().getDiaryById(row.id) })
        ui.onNodeWithText("일기").performClick()
        awaitText("한 줄만 쓰기")
        ui.onNodeWithContentDescription("기록하기").performClick()
        awaitText("AI 초안")
        ui.onNodeWithText("AI 초안").assertIsSelected()
        ui.onNodeWithTag("save_diary").assertIsNotEnabled()
        capture("editor")
    }
}
