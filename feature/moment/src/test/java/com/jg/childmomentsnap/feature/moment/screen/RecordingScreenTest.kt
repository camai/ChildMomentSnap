package com.jg.childmomentsnap.feature.moment.screen

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import com.jg.childmomentsnap.feature.moment.DiaryStep
import com.jg.childmomentsnap.feature.moment.RecordingState
import com.jg.childmomentsnap.feature.moment.VoiceRecordingUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class RecordingScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var uiState by mutableStateOf(VoiceRecordingUiState())
    private var hasVoicePermission by mutableStateOf(true)
    private var isVoiceFinalizing by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var generateCalls = 0
    private var cancelCalls = 0
    private var backCalls = 0
    private val savedContents = mutableListOf<String>()

    @Test
    fun `without voice permission text can be used to generate review and save`() {
        hasVoicePermission = false
        showScreen()
        compose.onNodeWithText("괜찮아요").performClick()
        compose.onNodeWithTag("moment_content").assertIsFocused()
        compose.onNodeWithTag("moment_content").performTextInput("촛불을 껐어")
        compose.onNodeWithText("이대로 AI 일기 만들기").performClick()

        compose.onNodeWithText("AI가 일기를 쓰고 있어요").assertIsNotEnabled()
        compose.onNodeWithTag("moment_content").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(1, generateCalls)
            uiState = uiState.copy(
                isGenerating = false,
                step = DiaryStep.REVIEW,
                editedContent = "AI 초안"
            )
        }

        compose.onNodeWithTag("moment_content").assertTextContains("AI 초안")
        compose.runOnIdle { assertEquals(emptyList<String>(), savedContents) }
        compose.onNodeWithTag("moment_content").performTextReplacement(" ")
        compose.onNodeWithText("저장하기").assertIsNotEnabled()
        compose.onNodeWithTag("moment_content").performTextReplacement("고친 일기")
        compose.onNodeWithText("저장하기").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("고친 일기"), savedContents) }
    }

    @Test
    fun `generation failure keeps the story and offers retry and manual writing`() {
        uiState = VoiceRecordingUiState(story = "이야기")
        errorMessage = "일기를 만들지 못했어요."
        showScreen()

        compose.onNodeWithText("일기를 만들지 못했어요.").assertIsDisplayed()
        compose.onNodeWithTag("moment_content").assertTextContains("이야기")
        compose.onNodeWithText("AI 일기 다시 만들기").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("직접 작성하기").assertIsDisplayed().performClick()
        compose.onNodeWithText("저장하기").assertIsEnabled()
        compose.onNodeWithTag("moment_content").assertTextContains("이야기")
    }

    @Test
    fun `cancel and system back stop generation without leaving`() {
        uiState = VoiceRecordingUiState(story = "이야기", isGenerating = true)
        showScreen()
        compose.onNodeWithText("취소").performClick()
        compose.onNodeWithText("이대로 AI 일기 만들기").assertIsEnabled()

        compose.runOnIdle { uiState = uiState.copy(isGenerating = true) }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("moment_content").assertTextContains("이야기")
        compose.runOnIdle {
            assertEquals(2, cancelCalls)
            assertEquals(0, backCalls)
        }
    }

    @Test
    fun `listening and finalizing voice block the next step`() {
        uiState = VoiceRecordingUiState(recordingState = RecordingState.RECODING)
        showScreen()
        compose.onNodeWithText("음성 입력을 멈추면 만들 수 있어요").assertIsNotEnabled()
        compose.onNodeWithText("직접 작성하기").assertIsNotEnabled()

        compose.runOnIdle {
            uiState = uiState.copy(recordingState = RecordingState.PAUSED)
            isVoiceFinalizing = true
        }
        compose.onNodeWithText("음성을 정리하고 있어요").assertIsNotEnabled()
        compose.onNodeWithText("직접 작성하기").assertIsNotEnabled()
    }

    @Test
    fun `back asks before discarding and is ignored while saving`() {
        uiState = VoiceRecordingUiState(step = DiaryStep.REVIEW, editedContent = "일기")
        showScreen()
        compose.onNodeWithContentDescription("뒤로 가기").performClick()
        compose.onNodeWithText("계속 작성하기").performClick()
        compose.onNodeWithTag("moment_content").assertTextContains("일기")

        compose.runOnIdle { uiState = uiState.copy(isSaving = true) }
        compose.onNodeWithText("저장하고 있어요").assertIsNotEnabled()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("작성을 그만둘까요?").assertDoesNotExist()

        compose.runOnIdle {
            assertEquals(0, backCalls)
            uiState = uiState.copy(isSaving = false)
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("내용 버리기").performClick()
        compose.runOnIdle { assertEquals(1, backCalls) }
    }

    private fun showScreen() {
        compose.setContent {
            MomentsTheme {
                RecordingScreen(
                    capturedPhotoPath = "",
                    step = uiState.step,
                    content = uiState.content,
                    onContentChange = {
                        uiState = if (uiState.step == DiaryStep.INPUT) {
                            uiState.copy(story = it)
                        } else {
                            uiState.copy(editedContent = it)
                        }
                    },
                    state = uiState.toRecordingControlsState(),
                    isGenerating = uiState.isGenerating,
                    isSaving = uiState.isSaving,
                    isVoiceFinalizing = isVoiceFinalizing,
                    hasUnsavedChanges = uiState.hasUnsavedChanges,
                    errorMessage = errorMessage,
                    hasVoicePermission = hasVoicePermission,
                    onGenerate = {
                        generateCalls++
                        uiState = uiState.copy(isGenerating = true)
                    },
                    onCancelGeneration = {
                        cancelCalls++
                        uiState = uiState.copy(isGenerating = false)
                    },
                    onWriteManually = {
                        uiState = uiState.copy(
                            step = DiaryStep.REVIEW,
                            editedContent = uiState.story
                        )
                    },
                    onSave = { savedContents += uiState.editedContent },
                    onBackClick = { backCalls++ }
                )
            }
        }
    }
}
