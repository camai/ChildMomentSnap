package com.jg.childmomentsnap.feature.home.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Created and released on the main thread for one utterance only. */
internal class AndroidVoiceEngine(context: Context, private val preferOffline: Boolean) :
    VoiceEngine, RecognitionListener {
    private val recognizer = if (preferOffline && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    ) {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    } else {
        SpeechRecognizer.createSpeechRecognizer(context)
    }
    private var listener: VoiceEngine.Listener? = null

    override fun start(listener: VoiceEngine.Listener) {
        this.listener = listener
        recognizer.setRecognitionListener(this)
        recognizer.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
        )
    }

    override fun stop() = recognizer.stopListening()

    override fun release(cancel: Boolean) {
        listener = null
        try {
            if (cancel) recognizer.cancel()
        } catch (_: RuntimeException) {
            // A disconnected service still needs destroy().
        } finally {
            try {
                recognizer.destroy()
            } catch (_: RuntimeException) {
                // The callback target has already been detached.
            }
        }
    }

    override fun onReadyForSpeech(params: Bundle?) {
        listener?.ready()
    }

    override fun onBeginningOfSpeech() {
        listener?.ready()
    }

    override fun onRmsChanged(rmsdB: Float) {
        listener?.volume(rmsdB)
    }

    override fun onEndOfSpeech() {
        listener?.ended()
    }

    override fun onResults(results: Bundle?) {
        val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        listener?.result(best)
    }

    override fun onError(error: Int) {
        val problem = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceProblem.SILENCE
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceProblem.PERMISSION
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                if (preferOffline) VoiceProblem.LANGUAGE else VoiceProblem.UNSUPPORTED
            else -> VoiceProblem.UNAVAILABLE
        }
        listener?.error(problem)
    }

    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onPartialResults(partialResults: Bundle?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    companion object {
        fun supported(context: Context): Boolean = try {
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) ||
                SpeechRecognizer.isRecognitionAvailable(context)
        } catch (_: RuntimeException) {
            false
        }
    }
}
