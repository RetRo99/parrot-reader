package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListenSyncTest {
    private val spans = listOf(SentenceSpan(0.0, 1.9), SentenceSpan(2.25, 9.4), SentenceSpan(9.75, 12.0))

    @Test
    fun `parses a timings file`() {
        val json = """{"book":"md","voice":"ava","sentences":[{"start":0.0,"end":1.9},{"start":2.25,"end":9.4}]}"""
        assertEquals(listOf(SentenceSpan(0.0, 1.9), SentenceSpan(2.25, 9.4)), parseTimings(json))
    }

    @Test
    fun `rejects bad timings`() {
        assertNull(parseTimings("not json"))
        assertNull(parseTimings("""{"sentences":[]}"""))
        assertNull(parseTimings("""{"sentences":[{"start":2.0,"end":1.0}]}"""))
        assertNull(parseTimings("""{"sentences":[{"start":0.0,"end":3.0},{"start":2.0,"end":4.0}]}"""))
        assertNull(parseTimings("""{"sentences":[{"start":-1.0,"end":1.0}]}"""))
        assertNull(parseTimings("""{"sentences":[{"start":0.0}]}"""))
    }

    @Test
    fun `playhead inside a sentence picks it`() {
        assertEquals(0, currentSentence(spans, 1.0))
        assertEquals(1, currentSentence(spans, 2.25))
        assertEquals(1, currentSentence(spans, 9.4))
        assertEquals(2, currentSentence(spans, 11.0))
    }

    @Test
    fun `a gap keeps the sentence just finished`() {
        assertEquals(0, currentSentence(spans, 2.0))
        assertEquals(1, currentSentence(spans, 9.5))
    }

    @Test
    fun `before the first and after the last`() {
        assertEquals(0, currentSentence(listOf(SentenceSpan(0.5, 2.0)), 0.1))
        assertEquals(2, currentSentence(spans, 99.0))
        assertEquals(0, currentSentence(spans, -1.0))
    }

    @Test
    fun `status words`() {
        assertEquals(ListenStatus.Playing(2, 3), listenStatus(isPlaying = true, isEnded = false, index = 1, count = 3))
        assertEquals(ListenStatus.Paused, listenStatus(isPlaying = false, isEnded = false, index = 1, count = 3))
        assertEquals(ListenStatus.Finished, listenStatus(isPlaying = false, isEnded = true, index = 2, count = 3))
        assertEquals(ListenStatus.Finished, listenStatus(isPlaying = true, isEnded = true, index = 2, count = 3))
    }

    @Test
    fun `tap seeks to the sentence start`() {
        assertEquals(2.25, seekTarget(spans, 1))
        assertEquals(9.75, seekTarget(spans, 2))
        assertNull(seekTarget(spans, 3))
        assertNull(seekTarget(spans, -1))
    }

    @Test
    fun `timer fallback spans follow text length and speed`() {
        val one = timerSpans(listOf("a".repeat(30), "b".repeat(15)), 1f)
        assertEquals(listOf(SentenceSpan(0.0, 2.0), SentenceSpan(2.35, 3.35)), one)
        val fast = timerSpans(listOf("a".repeat(30), "b".repeat(15)), 2f)
        assertEquals(1.0, fast[0].end)
    }

    @Test
    fun `clip paths per voice`() {
        assertEquals("audio/voices/kokoro_16.m4a", VoiceId.Theo.sampleAudioPath)
        assertEquals("audio/voices/kokoro_16-timings.json", VoiceId.Theo.sampleTimingsPath)
        assertEquals("audio/voices/supertonic_9.m4a", VoiceId("supertonic:9").sampleAudioPath)
    }

    @Test
    fun `saved speed becomes the player rate`() {
        assertEquals(1.0f, playerRate(1.0f))
        assertEquals(0.5f, playerRate(0.1f))
        assertEquals(3.0f, playerRate(9f))
        assertEquals(1.75f, playerRate(1.75f))
    }

    @Test
    fun `a missing clip is a timer highlight in dev and a calm message in release`() {
        assertEquals(MissingClipPlan.TimerHighlight, missingClipPlan(isDebug = true))
        assertEquals(MissingClipPlan.CalmMessage, missingClipPlan(isDebug = false))
    }
}
