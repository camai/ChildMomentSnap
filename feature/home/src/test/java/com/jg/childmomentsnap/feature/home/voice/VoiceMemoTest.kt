package com.jg.childmomentsnap.feature.home.voice

import android.Manifest
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w360dp-h800dp")
class VoiceMemoTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var enabled by mutableStateOf(true)
    private var visible by mutableStateOf(true)
    private val listening = mutableListOf<Boolean>()
    private val received = mutableListOf<String>()

    @Test
    fun noticePrecedesListeningAndOnlyTheFinalKoreanSentenceIsDelivered() {
        render()
        compose.onNodeWithText("말하기").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("외부 서버로 음성이 전송될 수 있어요", substring = true).assertIsDisplayed()
        compose.onNodeWithText("원음을 보관하지 않아요", substring = true).assertIsDisplayed()
        compose.onNodeWithText("직접 입력").performClick()
        compose.runOnIdle { assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer()) }
        val speech = start()
        val intent = speech.lastRecognizerIntent
        assertEquals("ko-KR", intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertTrue(intent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        assertFalse(intent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        compose.runOnIdle {
            speech.triggerOnReadyForSpeech(Bundle())
            speech.triggerOnRmsChanged(7f)
            speech.triggerOnPartialResults(results("아직 말하는 중"))
            assertTrue(received.isEmpty())
        }
        compose.onNodeWithText("말하기 완료").assertIsDisplayed()
        compose.onNodeWithContentDescription("마이크 음량").assertIsDisplayed()
        compose.runOnIdle { speech.triggerOnEndOfSpeech() }
        compose.onNodeWithText("말씀하신 내용을 글로 바꾸고 있어요").assertIsDisplayed()
        compose.runOnIdle {
            speech.triggerOnResults(results("눈이 왔어요", "다른 후보"))
            assertTrue(speech.isDestroyed)
            assertEquals(listOf("눈이 왔어요"), received)
            assertEquals(listOf(true, false), listening)
        }
    }

    @Test
    fun cancelDisableOrDisposeClosesRecognizerAndDoesNotChangeTheMemo() {
        render()
        val cancelled = start()
        compose.onNodeWithText("취소").performClick()
        compose.runOnIdle { assertTrue(cancelled.isDestroyed) }
        val disabled = start()
        compose.runOnIdle { enabled = false }
        compose.onNodeWithText("말하기").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(disabled.isDestroyed)
            enabled = true
        }
        val disposed = start()
        compose.runOnIdle { visible = false }
        compose.runOnIdle {
            assertTrue(disposed.isDestroyed)
            assertTrue(received.isEmpty())
            assertEquals(listOf(true, false, true, false, true, false), listening)
        }
    }

    @Test
    fun silenceReleasesMicrophoneAndOffersDirectInputWithoutRestarting() {
        render()
        val speech = start()
        compose.runOnIdle { speech.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH) }
        compose.onNodeWithText("목소리를 듣지 못했어요", substring = true).assertIsDisplayed()
        compose.onNodeWithText("다시 말하기").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(speech.isDestroyed)
            assertTrue(received.isEmpty())
            assertEquals(listOf(true, false), listening)
        }
    }

    private fun render() {
        shadowOf(compose.activity.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        compose.setContent {
            MomentsTheme {
                if (visible) VoiceMemo(
                    enabled = enabled,
                    onTranscript = { received += it },
                    onListening = { listening += it }
                )
            }
        }
    }

    private fun start(): ShadowSpeechRecognizer {
        compose.onNodeWithText("말하기").performClick()
        compose.onNodeWithText("말하기 시작").performClick()
        return compose.runOnIdle { shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()) }
    }

    private fun results(vararg items: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(*items))
    }
}
