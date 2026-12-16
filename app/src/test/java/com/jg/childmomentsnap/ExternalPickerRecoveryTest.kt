package com.jg.childmomentsnap

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.jg.childmomentsnap.apps.MainActivity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 새 Activity와 새 ViewModel에 저장 상태와 늦게 온 사진 결과만 전달한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExternalPickerRecoveryTest {
    @org.junit.After fun releaseFixture() = releaseDiaryFixture()

    @get:Rule val ui = createEmptyComposeRule()

    private fun awaitText(text: String) {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun childHome(): org.robolectric.android.controller.ActivityController<MainActivity> {
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        awaitText("내 기기에서 시작하기")
        ui.onNodeWithTag("child_name").performTextInput("봄이")
        ui.onNodeWithText("내 기기에서 시작하기").performScrollTo().performClick()
        awaitText("한 줄만 쓰기")
        return host
    }

    @Test fun aLateResultFromADeletedEditNeverAttachesToTheNextDiary() {
        val first = childHome()
        ui.onNodeWithText("한 줄만 쓰기").performScrollTo().performClick()
        val story = "원문이 있던 일기"
        ui.onNodeWithTag("diary_content").performTextInput(story)
        ui.onNodeWithTag("save_diary").performClick()
        awaitText("Moments")
        awaitText(story)
        ui.onNodeWithText(story).performClick()
        ui.onNodeWithText("수정하기").performScrollTo().performClick()
        ui.onNodeWithText("사진 선택").performScrollTo().performClick()
        val request = checkNotNull(shadowOf(first.get()).nextStartedActivityForResult)
        val state = Bundle()
        val dao = DiaryDatabase.getInstance(first.get()).diaryDao()
        first.pause().stop().saveInstanceState(state).destroy()
        runBlocking { dao.deleteDiary(dao.getDiaryList(LocalDate.now().toString()).single()) }
        val next = Robolectric.buildActivity(MainActivity::class.java)
        try {
            next.create(state).start().restoreInstanceState(state)
            val uri = Uri.parse("content://cms.test/old-result")
            check(next.get().activityResultRegistry.dispatchResult(request.requestCode,
                Activity.RESULT_OK, Intent().setData(uri)))
            next.resume().visible().windowFocusChanged(true)
            awaitText("한 줄만 쓰기")
            ui.onNodeWithText("한 줄만 쓰기").performScrollTo().performClick()
            awaitText("사진 선택")
            ui.waitForIdle()
            ui.onNodeWithText("사진 바꾸기").assertDoesNotExist()
            ui.onNodeWithTag("save_diary").assertIsNotEnabled()
        } finally {
            next.close()
        }
    }

    @Test fun externalCameraRestoresTheRightScratchFileAndReleasesItOnlyAfterSaving() {
        val first = childHome()
        ui.onNodeWithText("한 줄만 쓰기").performScrollTo().performClick()
        val story = "촬영 전 적어 둔 말"
        ui.onNodeWithTag("diary_content").performTextInput(story)
        ui.onNodeWithText("촬영").performScrollTo().performClick()
        val request = checkNotNull(shadowOf(first.get()).nextStartedActivityForResult)
        val file = checkNotNull(File(first.get().cacheDir, "camera").listFiles()).single { it.extension == "jpg" }
        val state = Bundle()
        first.pause().stop().saveInstanceState(state).destroy()
        file.outputStream().use { stream ->
            val pixels = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888)
            pixels.eraseColor(0xff747576.toInt())
            check(pixels.compress(Bitmap.CompressFormat.JPEG, 95, stream))
            pixels.recycle()
        }
        val image = file.readBytes()
        val next = Robolectric.buildActivity(MainActivity::class.java)
        try {
            next.create(state).start().restoreInstanceState(state)
            check(next.get().activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, null))
            next.resume().visible().windowFocusChanged(true)
            awaitText("사진 바꾸기")
            ui.onNodeWithTag("diary_content").assertTextContains(story)
            assertTrue(file.isFile)
            ui.onNodeWithTag("save_diary").performClick()
            awaitText("Moments")
            awaitText(story)
            val dao = DiaryDatabase.getInstance(next.get()).diaryDao()
            val row = runBlocking { dao.getDiaryList(LocalDate.now().toString()).single() }
            assertTrue(File(checkNotNull(Uri.parse(row.imagePath).path)).readBytes().contentEquals(image))
            assertFalse(file.exists())
        } finally {
            next.close()
        }
    }

    @Test fun systemMayRebuildTheScreenWhilePickingAPhoto() {
        val first = childHome()
        val today = LocalDate.now()
        val day = if (today.dayOfWeek == DayOfWeek.SUNDAY) today else today.minusDays(1)
        val label = day.format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN))
        ui.onNodeWithContentDescription(label).performClick()
        ui.onNodeWithContentDescription("기록하기").performClick()
        awaitText("AI 초안")
        val story = "숨바꼭질은 봄이가 이겼다"
        ui.onNodeWithTag("diary_content").performTextInput(story)
        ui.onNodeWithText("사진 선택").performScrollTo().performClick()
        val request = checkNotNull(shadowOf(first.get()).nextStartedActivityForResult)
        val state = Bundle()
        first.pause().stop().saveInstanceState(state).destroy()
        val next = Robolectric.buildActivity(MainActivity::class.java)
        try {
            next.create(state).start().restoreInstanceState(state)
            val uri = Uri.parse("content://cms.test/restored")
            val image = ByteArrayOutputStream().use { output ->
                val pixels = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
                pixels.eraseColor(0xffaca2ce.toInt())
                check(pixels.compress(Bitmap.CompressFormat.PNG, 100, output))
                pixels.recycle()
                output.toByteArray()
            }
            shadowOf(next.get().contentResolver).registerInputStreamSupplier(uri) { image.inputStream() }
            assertTrue(next.get().activityResultRegistry.dispatchResult(request.requestCode,
                Activity.RESULT_OK, Intent().setData(uri)))
            next.resume().visible().windowFocusChanged(true)
            awaitText("사진 바꾸기")
            ui.onNodeWithText("${day.year}년 $label").assertExists()
            ui.onNodeWithTag("diary_content").assertTextContains(story)
            ui.onNodeWithText("봄이").assertIsSelected()
            ui.onNodeWithTag("save_diary").performClick()
            awaitText("Moments")
            awaitText(story)
            val dao = DiaryDatabase.getInstance(next.get()).diaryDao()
            val row = runBlocking { dao.getDiaryList(day.toString()).single() }
            assertEquals(story, row.content)
            assertTrue(File(checkNotNull(Uri.parse(row.imagePath).path)).readBytes().contentEquals(image))
        } finally {
            next.close()
        }
    }
}

// Robolectric can share one SDK class loader across temporary application directories.
internal fun releaseDiaryFixture() {
    val instance = DiaryDatabase::class.java.getDeclaredField("Instance").apply { isAccessible = true }
    val opened = instance.get(null) as? DiaryDatabase
    instance.set(null, null)
    opened?.close()
}
