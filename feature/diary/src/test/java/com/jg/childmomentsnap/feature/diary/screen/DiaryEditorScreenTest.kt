package com.jg.childmomentsnap.feature.diary.screen

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiaryEditorScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var content by mutableStateOf("")
    private var isSaving by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var backCalls = 0
    private var saveCalls = 0

    @Test
    fun `body input enables save and uses the selected day`() {
        showEditor()
        compose.onNodeWithText("2025년 2월 14일 금요일").assertIsDisplayed()
        compose.onNodeWithText("저장하기").assertIsNotEnabled()
        compose.onNodeWithTag("diary_content").performTextInput(" \n ")
        compose.onNodeWithText("저장하기").assertIsNotEnabled()
        compose.onNodeWithTag("diary_content").performTextInput("아이의 첫 걸음")
        compose.onNodeWithText("저장하기").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, saveCalls) }
    }

    @Test
    fun `clean back exits immediately`() {
        showEditor()
        compose.onNodeWithContentDescription("뒤로가기").performClick()
        compose.runOnIdle { assertEquals(1, backCalls) }
    }

    @Test
    fun `toolbar back asks before discarding and keep editing preserves text`() {
        content = "아직 쓰는 중"
        showEditor()
        compose.onNodeWithContentDescription("뒤로가기").performClick()
        compose.onNodeWithText("저장하지 않은 내용이 사라집니다.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, backCalls) }
        compose.onNodeWithText("계속 작성하기").performClick()
        compose.onNodeWithTag("diary_content").assertTextContains("아직 쓰는 중")
        compose.onNodeWithContentDescription("뒤로가기").performClick()
        compose.onNodeWithText("내용 버리기").performClick()
        compose.runOnIdle { assertEquals(1, backCalls) }
    }

    @Test
    fun `system back also asks before discarding`() {
        content = "아직 쓰는 중"
        showEditor()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("작성을 그만둘까요?").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, backCalls) }
        compose.onNodeWithText("내용 버리기").performClick()
        compose.runOnIdle { assertEquals(1, backCalls) }
    }

    @Test
    fun `saving blocks body save toolbar back and system back`() {
        content = "저장 중인 일기"
        isSaving = true
        showEditor()
        compose.onNodeWithTag("diary_content").assertIsNotEnabled()
        compose.onNodeWithText("저장 중…").assertIsNotEnabled()
        compose.onNodeWithContentDescription("뒤로가기").assertIsNotEnabled()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle {
            assertEquals(0, backCalls)
            assertEquals(0, saveCalls)
        }
    }

    @Test
    fun `save error leaves body visible and allows retry`() {
        content = "아이와 산책"
        error = "일기를 저장하지 못했어요. 다시 시도해 주세요."
        showEditor()
        compose.onNodeWithText(error!!).assertIsDisplayed()
        compose.onNodeWithTag("diary_content").assertTextContains("아이와 산책")
        compose.onNodeWithText("저장하기").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, saveCalls) }
    }

    private fun showEditor() {
        compose.setContent {
            MomentsTheme {
                DiaryEditorScreen(
                    dateText = "2025-02-14",
                    content = content,
                    isSaving = isSaving,
                    errorMessage = error,
                    hasUnsavedChanges = content.isNotEmpty(),
                    onContentChange = { content = it },
                    onSave = { saveCalls++ },
                    onBack = { backCalls++ },
                )
            }
        }
    }
}
