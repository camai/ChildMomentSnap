package com.jg.childmomentsnap.feature.home.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionTest {
    private var now = 0L
    private var supported = true
    private var permissionRequests = 0
    private val engines = mutableListOf<FakeEngine>()
    private val listening = mutableListOf<Boolean>()
    private val transcripts = mutableListOf<String>()
    private val session = VoiceSession(
        supported = { supported },
        create = { preferOffline -> FakeEngine(preferOffline).also(engines::add) },
        elapsedMillis = { now },
        onListening = { listening += it },
        onTranscript = { transcripts += it }
    )

    private fun request(granted: Boolean = true) {
        session.request(granted) { permissionRequests++ }
    }

    @Test
    fun unavailableDeviceAndDeniedPermissionNeverOpenTheMicrophone() {
        supported = false
        request(granted = false)
        assertEquals(VoiceProblem.UNSUPPORTED, session.state.problem)
        assertEquals(0, permissionRequests)
        supported = true
        request(granted = false)
        request(granted = false)
        assertEquals(1, permissionRequests)
        session.permissionResult(granted = false, resumed = true)
        assertEquals(VoiceProblem.PERMISSION, session.state.problem)
        assertTrue(engines.isEmpty())
        assertTrue(listening.isEmpty())
    }

    @Test
    fun permissionWhilePausedWaitsForResumeAndScreenExitRejectsLateGrant() {
        request(granted = false)
        session.cancel()
        session.permissionResult(granted = true, resumed = true)
        assertTrue(engines.isEmpty())
        request(granted = false)
        session.permissionResult(granted = true, resumed = false)
        assertTrue(engines.isEmpty())
        session.resume()
        session.resume()
        request()
        assertEquals(1, engines.size)
        assertTrue(engines.single().preferOffline)
        session.cancel()
        assertEquals(listOf(true, false), listening)
    }

    @Test
    fun stopWaitsForExactlyOneFinalResultAndFreezesTime() {
        request()
        val engine = engines.single()
        engine.events.ready()
        now = 2_400
        session.tick()
        engine.events.volume(Float.NaN)
        repeat(30) { engine.events.volume(it.toFloat()) }
        assertEquals(24, session.state.levels.size)
        assertTrue(session.state.levels.all { it in 0f..1f })
        session.stop()
        session.stop()
        engine.events.ended()
        assertEquals(1, engine.stops)
        now += 5_000
        session.tick()
        assertEquals(2L, session.state.seconds)
        assertEquals(VoicePhase.FINISHING, session.state.phase)
        assertEquals(listOf(true), listening)
        engine.events.result("  오늘의 한 줄 ")
        engine.events.result("늦은 문장")
        assertEquals(listOf("오늘의 한 줄"), transcripts)
        assertEquals(listOf(false), engine.released)
        assertEquals(listOf(true, false), listening)
        assertEquals(VoiceState(), session.state)
    }

    @Test
    fun cancellationIgnoresCallbacksEvenWhenAnotherUtteranceHasStarted() {
        request()
        val old = engines.single()
        old.events.ready()
        session.cancel()
        request()
        old.events.error(VoiceProblem.UNAVAILABLE)
        old.events.result("취소된 문장")
        assertEquals(VoicePhase.STARTING, session.state.phase)
        engines.last().events.result("새 문장")
        assertEquals(listOf("새 문장"), transcripts)
        assertEquals(listOf(true), old.released)
        assertEquals(listOf(true, false, true, false), listening)
    }

    @Test
    fun noMatchOrMissingLanguageNeedsAnExplicitRetry() {
        request()
        engines.single().events.result("   ")
        assertEquals(VoiceProblem.SILENCE, session.state.problem)
        assertEquals(1, engines.size)
        request()
        engines.last().events.error(VoiceProblem.LANGUAGE)
        assertEquals(2, engines.size)
        request()
        assertFalse(engines.last().preferOffline)
        engines.last().events.error(VoiceProblem.UNAVAILABLE)
        assertTrue(transcripts.isEmpty())
        assertFalse(session.state.active)
    }

    @Test
    fun timeoutsReleaseBothStartupAndFinalizationWithoutSendingText() {
        request()
        now = 12_000
        session.tick()
        assertEquals(VoiceProblem.UNAVAILABLE, session.state.problem)
        request()
        engines.last().events.ended()
        now += 12_000
        session.tick()
        assertEquals(VoiceProblem.UNAVAILABLE, session.state.problem)
        assertTrue(engines.all { it.released == listOf(true) })
        assertTrue(transcripts.isEmpty())
    }

    private class FakeEngine(val preferOffline: Boolean) : VoiceEngine {
        lateinit var events: VoiceEngine.Listener
        var stops = 0
        val released = mutableListOf<Boolean>()

        override fun start(listener: VoiceEngine.Listener) {
            events = listener
        }

        override fun stop() {
            stops++
        }

        override fun release(cancel: Boolean) {
            released += cancel
            if (cancel) events.result("취소 도중 도착한 문장")
        }
    }
}
