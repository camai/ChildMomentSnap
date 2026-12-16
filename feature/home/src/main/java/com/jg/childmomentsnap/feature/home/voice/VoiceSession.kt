package com.jg.childmomentsnap.feature.home.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class VoicePhase { IDLE, PERMISSION, WAITING_FOR_RESUME, STARTING, LISTENING, FINISHING }

internal enum class VoiceProblem {
    PERMISSION, SILENCE, UNSUPPORTED, LANGUAGE, INTERRUPTED, UNAVAILABLE
}

internal data class VoiceState(
    val phase: VoicePhase = VoicePhase.IDLE,
    val problem: VoiceProblem? = null,
    val seconds: Long = 0,
    val levels: List<Float> = emptyList()
) {
    val active: Boolean get() = phase == VoicePhase.STARTING || phase == VoicePhase.LISTENING ||
        phase == VoicePhase.FINISHING
}

internal interface VoiceEngine {
    interface Listener {
        fun ready()
        fun volume(db: Float)
        fun ended()
        fun result(text: String?)
        fun error(problem: VoiceProblem)
    }

    fun start(listener: Listener)
    fun stop()
    fun release(cancel: Boolean)
}

/** A single user-initiated utterance. No automatic retry, saved audio or partial text. */
internal class VoiceSession(
    private val supported: () -> Boolean,
    private val create: (preferOffline: Boolean) -> VoiceEngine,
    private val elapsedMillis: () -> Long,
    private val onTranscript: (String) -> Unit,
    private val onListening: (Boolean) -> Unit
) {
    var state by mutableStateOf(VoiceState())
        private set
    private var engine: VoiceEngine? = null
    private var preferOffline = true
    private var since = 0L

    fun request(hasPermission: Boolean, askPermission: () -> Unit) {
        if (state.phase != VoicePhase.IDLE) return
        // Only an explicit retry after a missing Korean model may opt into the system service.
        preferOffline = state.problem != VoiceProblem.LANGUAGE
        if (!supported()) {
            state = VoiceState(problem = VoiceProblem.UNSUPPORTED)
            return
        }
        if (hasPermission) {
            begin()
        } else {
            state = VoiceState(phase = VoicePhase.PERMISSION)
            askPermission()
        }
    }

    fun permissionResult(granted: Boolean, resumed: Boolean) {
        if (state.phase != VoicePhase.PERMISSION) return
        when {
            !granted -> state = VoiceState(problem = VoiceProblem.PERMISSION)
            !resumed -> state = VoiceState(phase = VoicePhase.WAITING_FOR_RESUME)
            else -> begin()
        }
    }

    fun resume() {
        if (state.phase == VoicePhase.WAITING_FOR_RESUME) begin()
    }

    private fun begin() {
        val current = try {
            create(preferOffline)
        } catch (_: SecurityException) {
            state = VoiceState(problem = VoiceProblem.PERMISSION)
            return
        } catch (_: RuntimeException) {
            state = VoiceState(problem = VoiceProblem.UNSUPPORTED)
            return
        }
        engine = current
        state = VoiceState(phase = VoicePhase.STARTING)
        since = elapsedMillis()
        onListening(true)
        try {
            current.start(Events(current))
        } catch (_: SecurityException) {
            if (engine === current) cancel(VoiceProblem.PERMISSION)
        } catch (_: RuntimeException) {
            if (engine === current) cancel(VoiceProblem.UNAVAILABLE)
        }
    }

    private inner class Events(private val owner: VoiceEngine) : VoiceEngine.Listener {
        override fun ready() {
            if (engine !== owner || state.phase != VoicePhase.STARTING) return
            since = elapsedMillis()
            state = VoiceState(phase = VoicePhase.LISTENING)
        }

        override fun volume(db: Float) {
            if (engine !== owner || state.phase != VoicePhase.LISTENING || !db.isFinite()) return
            val level = ((db + 2f) / 12f).coerceIn(0f, 1f)
            state = state.copy(levels = state.levels.takeLast(23) + level)
        }

        override fun ended() {
            if (engine === owner && state.phase != VoicePhase.FINISHING) finishing()
        }

        override fun result(text: String?) {
            if (engine !== owner) return
            val finalText = text?.trim().orEmpty()
            if (finalText.isBlank()) {
                finish(VoiceProblem.SILENCE, cancel = false)
            } else {
                finish(null, cancel = false)
                onTranscript(finalText)
            }
        }

        override fun error(problem: VoiceProblem) {
            if (engine === owner) finish(problem, cancel = false)
        }
    }

    fun stop() {
        if (state.phase != VoicePhase.LISTENING) return
        finishing()
        try {
            engine?.stop()
        } catch (_: RuntimeException) {
            cancel(VoiceProblem.UNAVAILABLE)
        }
    }

    private fun finishing() {
        since = elapsedMillis()
        state = state.copy(phase = VoicePhase.FINISHING)
    }

    fun tick() {
        val elapsed = elapsedMillis() - since
        when (state.phase) {
            VoicePhase.LISTENING -> state = state.copy(seconds = elapsed / 1_000L)
            // A stalled service must not keep the editor or microphone busy indefinitely.
            VoicePhase.STARTING, VoicePhase.FINISHING -> if (elapsed >= 12_000L) {
                cancel(VoiceProblem.UNAVAILABLE)
            }
            else -> Unit
        }
    }

    fun cancel(problem: VoiceProblem? = null) {
        if (state.phase != VoicePhase.IDLE) finish(problem, cancel = true)
    }

    private fun finish(problem: VoiceProblem?, cancel: Boolean) {
        val previous = engine
        // Invalidate first. Some recognizers send a final callback from cancel().
        engine = null
        state = VoiceState(problem = problem)
        if (previous != null) {
            previous.release(cancel)
            onListening(false)
        }
    }
}
