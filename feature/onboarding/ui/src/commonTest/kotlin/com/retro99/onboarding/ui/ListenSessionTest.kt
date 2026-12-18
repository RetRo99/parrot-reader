package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.ListenStatus
import com.retro99.onboarding.domain.SentenceSpan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeListenPlayer(override var durationSec: Double = 12.0) : ListenPlayer {
    override var positionSec = 0.0
    override var isPlaying = false
    override var isEnded = false
    var appliedRate = 1f
    var released = false
    override var hasFailed = false
    var loads = 0
    override fun load(uri: String, bytes: ByteArray) { loads++ }
    override fun play() { if (isEnded) { positionSec = 0.0; isEnded = false }; isPlaying = true }
    override fun pause() { isPlaying = false }
    override fun seekTo(seconds: Double) { positionSec = seconds; isEnded = false }
    override fun setRate(rate: Float) { appliedRate = rate }
    override fun release() { released = true; isPlaying = false }
    fun finish() { positionSec = durationSec; isPlaying = false; isEnded = true }
}

class ListenSessionTest {
    private val spans = listOf(SentenceSpan(0.0, 1.9), SentenceSpan(2.25, 9.4), SentenceSpan(9.75, 12.0))

    @Test
    fun `highlight follows the player`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        assertEquals(ListenView(0, ListenStatus.Paused), s.view())
        s.togglePlay()
        p.positionSec = 3.0
        assertEquals(ListenView(1, ListenStatus.Playing(2, 3)), s.view())
        p.positionSec = 10.0
        assertEquals(ListenView(2, ListenStatus.Playing(3, 3)), s.view())
    }

    @Test
    fun `no sentence is highlighted before play and after the end`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        assertEquals(null, s.view().highlighted)
        s.togglePlay(); p.positionSec = 3.0
        assertEquals(1, s.view().highlighted)
        s.togglePlay()
        assertEquals(1, s.view().highlighted)
        s.togglePlay(); p.finish()
        assertEquals(null, s.view().highlighted)
    }

    @Test
    fun `play then pause`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        s.togglePlay(); assertTrue(p.isPlaying)
        s.togglePlay(); assertEquals(ListenStatus.Paused, s.view().status)
    }

    @Test
    fun `tapping a sentence seeks to its start and plays`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        s.tapSentence(2)
        assertEquals(9.75, p.positionSec)
        assertTrue(p.isPlaying)
        assertEquals(2, s.view().index)
    }

    @Test
    fun `the end says Finished and play starts over`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        s.togglePlay(); p.finish()
        assertEquals(ListenView(2, ListenStatus.Finished), s.view())
        s.togglePlay()
        assertEquals(0.0, p.positionSec)
        assertEquals(ListenView(0, ListenStatus.Playing(1, 3)), s.view())
    }

    @Test
    fun `a clip that fails to load later is reported by the session`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        assertTrue(!s.failed())
        p.hasFailed = true
        assertTrue(s.failed())
    }

    @Test
    fun `stop pauses and releases`() {
        val p = FakeListenPlayer(); val s = ListenSession(p, spans)
        s.togglePlay(); s.stop()
        assertTrue(!p.isPlaying)
        s.release(); assertTrue(p.released)
    }
    private val three = listOf(SentenceSpan(0.0, 1.9), SentenceSpan(2.25, 9.4), SentenceSpan(9.75, 12.0))

    @Test
    fun `a voice change while playing seeks to the same sentence in the new clip and plays`() {
        val p = FakeListenPlayer()
        val other = listOf(SentenceSpan(0.0, 2.5), SentenceSpan(2.9, 10.0), SentenceSpan(10.4, 12.0))
        ListenSession(p, other).carryOver(ListenView(1, ListenStatus.Playing(2, 3)))
        assertEquals(2.9, p.positionSec)
        assertEquals(true, p.isPlaying)
    }

    @Test
    fun `a voice change while paused keeps the sentence and stays paused`() {
        val p = FakeListenPlayer()
        ListenSession(p, three).carryOver(ListenView(2, ListenStatus.Paused))
        assertEquals(9.75, p.positionSec)
        assertEquals(false, p.isPlaying)
    }

    @Test
    fun `a voice change after the clip finished waits at the start`() {
        val p = FakeListenPlayer()
        ListenSession(p, three).carryOver(ListenView(2, ListenStatus.Finished))
        assertEquals(0.0, p.positionSec)
        assertEquals(false, p.isPlaying)
    }
}

class TimerPlayerTest {
    private var now = 100.0
    private val spans = listOf(SentenceSpan(0.0, 2.0), SentenceSpan(2.35, 3.35))

    @Test
    fun `position advances only while playing`() {
        val t = TimerPlayer(spans) { now }
        assertEquals(0.0, t.positionSec)
        t.play(); now += 1.5
        assertEquals(1.5, t.positionSec, 1e-9)
        t.pause(); now += 10
        assertEquals(1.5, t.positionSec, 1e-9)
    }

    @Test
    fun `it ends at the last sentence`() {
        val t = TimerPlayer(spans) { now }
        t.play(); now += 5
        assertTrue(t.isEnded); assertTrue(!t.isPlaying)
        assertEquals(3.35, t.positionSec, 1e-9)
        t.play(); assertEquals(0.0, t.positionSec, 1e-9); assertTrue(t.isPlaying)
    }

    @Test
    fun `seek moves the clock`() {
        val t = TimerPlayer(spans) { now }
        t.seekTo(2.35); t.play(); now += 0.5
        assertEquals(2.85, t.positionSec, 1e-9)
    }

}
