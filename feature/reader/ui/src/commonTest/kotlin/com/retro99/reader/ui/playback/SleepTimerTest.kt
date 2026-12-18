package com.retro99.reader.ui.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L

private fun book(uuid: String) = NowPlayingInfo("s", uuid, com.retro99.books.domain.model.BookType.AUDIOBOOK, "t", null)

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {

    private class FakeAudio : NowPlayingProvider {
        val info = MutableStateFlow<NowPlayingInfo?>(book("book1"))
        override val nowPlayingInfo: StateFlow<NowPlayingInfo?> = info
        var position: Long? = null
        override val positionMs: Long? get() = position
        override val isPlaying = MutableStateFlow(true)
        val volumes = mutableListOf<Float>()
        var pauses = 0
        val seeksBack = mutableListOf<Long>()
        override fun seekBack(ms: Long) {
            seeksBack += ms
            position = position?.minus(ms)
        }
        var chapterEnd: (() -> Boolean)? = null
        override fun armChapterSleepTimer(session: ListeningSession, take: () -> Boolean): Boolean {
            chapterEnd = take
            return true
        }
        override fun togglePlayPause() = Unit
        override fun stop() = Unit
        override fun pause() {
            pauses++
            isPlaying.value = false
        }
        override fun setVolume(volume: Float) {
            volumes += volume
        }
    }

    private val audio = FakeAudio()

    /** The timer stopped playback at [position] of book1; returns the timer. */
    private fun TestScope.stopped(position: Long? = null, length: Long = MINUTE): SleepTimer {
        val timer = timer()
        audio.position = position
        timer.start(length)
        pass(length)
        assertEquals(1, audio.pauses)
        return timer
    }

    private fun TestScope.timer() = SleepTimer(audio, backgroundScope, now = { currentTime })

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `a timer from the mini player cannot pause a replacement session`() = runTest {
        val timer = timer()
        timer.start(MINUTE, session = book("book1").listeningSession)
        pass(MINUTE / 2)
        audio.info.value = book("book2")
        pass(MINUTE)
        assertEquals(0, audio.pauses)
        assertNull(timer.state.value)
    }

    @Test
    fun `chapter sleep pauses once and rejects a callback from an older timer`() = runTest {
        val timer = timer()
        val session = book("book1").listeningSession
        timer.startAtChapterEnd(session)
        val earlier = assertNotNull(audio.chapterEnd)
        timer.startAtChapterEnd(session)
        val current = assertNotNull(audio.chapterEnd)
        assertFalse(earlier())
        assertEquals(session, timer.chapterEndSession.value)
        assertTrue(current())
        assertNull(timer.chapterEndSession.value)
        assertFalse(timer.endedPlayback)
        assertFalse(current())
    }

    @Test
    fun `it counts down while playing and pauses at the end`() = runTest {
        val timer = timer()
        timer.start(10 * MINUTE)
        pass(MINUTE)
        assertEquals(9 * MINUTE, timer.state.value?.remainingMs)
        pass(9 * MINUTE)
        assertEquals(1, audio.pauses)
        assertNull(timer.state.value)
    }

    @Test
    fun `the time left stops while paused`() = runTest {
        val timer = timer()
        timer.start(10 * MINUTE)
        pass(MINUTE)
        audio.isPlaying.value = false
        pass(5 * MINUTE)
        assertEquals(9 * MINUTE, timer.state.value?.remainingMs)
        audio.isPlaying.value = true
        pass(MINUTE)
        assertEquals(8 * MINUTE, timer.state.value?.remainingMs)
    }

    @Test
    fun `a late tick still takes off the time that passed`() = runTest {
        var clock = 0L
        val timer = SleepTimer(audio, backgroundScope, now = { clock })
        timer.start(10 * MINUTE)
        runCurrent()
        clock = 3 * MINUTE
        pass(1_000)
        assertEquals(7 * MINUTE, timer.state.value?.remainingMs)
    }

    @Test
    fun `a pause the device slept through is not counted as listening`() = runTest {
        var clock = 0L
        val timer = SleepTimer(audio, backgroundScope, now = { clock })
        timer.start(10 * MINUTE)
        audio.isPlaying.value = false
        clock += 1_000
        pass(1_000)
        clock += 5 * MINUTE
        audio.isPlaying.value = true
        pass(1_000)
        assertEquals(0, audio.pauses)
        assertTrue(timer.state.value!!.remainingMs > 9 * MINUTE)
    }

    @Test
    fun `the volume falls over the last 30 seconds and comes back after the pause`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(29_000)
        assertTrue(audio.volumes.isEmpty())
        pass(16_000)
        assertEquals(0.5f, audio.volumes.last(), 0.02f)
        assertEquals(audio.volumes, audio.volumes.sortedDescending())
        pass(15_000)
        assertEquals(1, audio.pauses)
        assertEquals(1f, audio.volumes.last())
    }

    @Test
    fun `the next Play after the timer stopped playback rewinds by the fade length`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(MINUTE)
        assertEquals(1, audio.pauses)
        assertTrue(audio.seeksBack.isEmpty())
        audio.isPlaying.value = true
        pass(1_000)
        assertEquals(listOf(30_000L), audio.seeksBack)
    }

    @Test
    fun `a pause by hand or a cancelled timer rewinds nothing`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(10_000)
        audio.isPlaying.value = false
        pass(1_000)
        audio.isPlaying.value = true
        pass(1_000)
        timer.cancel()
        pass(MINUTE)
        assertTrue(audio.seeksBack.isEmpty())
    }

    @Test
    fun `with the fade off there is no fade a hard stop and no rewind`() = runTest {
        var saved: Boolean? = null
        val timer = SleepTimer(audio, backgroundScope, now = { currentTime }, saveFadeOut = { saved = it })
        timer.setFadeOut(false)
        assertEquals(false, saved)
        timer.start(MINUTE)
        pass(50_000)
        assertTrue(audio.volumes.isEmpty())
        pass(10_000)
        assertEquals(1, audio.pauses)
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.seeksBack.isEmpty())
    }

    @Test
    fun `the fade switch starts from the stored choice`() = runTest {
        val timer = SleepTimer(audio, backgroundScope, now = { currentTime }, readFadeOut = { false })
        assertFalse(timer.fadeOut.value)
    }

    @Test
    fun `switching the fade off during the fade brings the volume back`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(50_000)
        assertTrue(audio.volumes.last() < 1f)
        timer.setFadeOut(false)
        assertEquals(1f, audio.volumes.last())
        pass(1_000)
        assertEquals(1f, audio.volumes.last())
    }

    @Test
    fun `extending during the fade brings the volume back and keeps counting`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(50_000)
        timer.extend(5 * MINUTE)
        pass(1_000)
        assertEquals(1f, audio.volumes.last())
        assertTrue(timer.state.value!!.remainingMs in (5 * MINUTE + 8_000)..(5 * MINUTE + 10_000))
        assertNull(timer.state.value?.chosenMs)
    }

    @Test
    fun `cancelling during the fade brings the volume back and never pauses`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(50_000)
        timer.cancel()
        pass(MINUTE)
        assertEquals(1f, audio.volumes.last())
        assertEquals(0, audio.pauses)
        assertNull(timer.state.value)
    }

    @Test
    fun `pausing during the fade brings the volume back`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(50_000)
        audio.isPlaying.value = false
        pass(3_000)
        assertEquals(1f, audio.volumes.last())
        assertNotNull(timer.state.value)
    }

    @Test
    fun `a short gap during the fade keeps the fade`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(45_000)
        val fadedTo = audio.volumes.last()
        audio.volumes.clear()
        audio.isPlaying.value = false
        pass(1_000)
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.volumes.max() <= fadedTo, "volume went up to ${audio.volumes.max()}")
    }

    @Test
    fun `starting again replaces the timer`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(50_000)
        timer.start(15 * MINUTE)
        assertEquals(1f, audio.volumes.last())
        assertEquals(15 * MINUTE, timer.state.value?.chosenMs)
        pass(14 * MINUTE)
        assertEquals(0, audio.pauses)
    }

    @Test
    fun `the warning shows once in the last minute`() = runTest {
        val timer = timer()
        timer.start(3 * MINUTE)
        pass(MINUTE)
        assertFalse(timer.state.value!!.warning)
        pass(MINUTE + 1_000)
        assertTrue(timer.state.value!!.warning)
        timer.dismissWarning()
        pass(2_000)
        assertFalse(timer.state.value!!.warning)
    }

    @Test
    fun `a timer of a minute or less gives no warning`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(5_000)
        assertFalse(timer.state.value!!.warning)
    }

    @Test
    fun `a timer paused for an hour is dropped`() = runTest {
        val timer = timer()
        timer.start(10 * MINUTE)
        audio.isPlaying.value = false
        pass(59 * MINUTE)
        assertNotNull(timer.state.value)
        pass(2 * MINUTE)
        assertNull(timer.state.value)
        assertEquals(0, audio.pauses)
    }

    @Test
    fun `it ended playback until somebody plays again however long that takes`() = runTest {
        val timer = timer()
        assertFalse(timer.endedPlayback)
        timer.start(MINUTE)
        pass(MINUTE)
        assertTrue(timer.endedPlayback)
        pass(5 * MINUTE)
        assertTrue(timer.endedPlayback)
    }

    @Test
    fun `playing again by hand clears it so the book that ends then goes on to the next`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(MINUTE)
        assertTrue(timer.endedPlayback)
        audio.isPlaying.value = true
        pass(1_000)
        assertFalse(timer.endedPlayback)
    }

    @Test
    fun `a new timer starts clean`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(MINUTE)
        audio.isPlaying.value = true
        timer.start(10 * MINUTE)
        assertFalse(timer.endedPlayback)
    }

    @Test
    fun `a timer cancelled or with plenty left did not end playback`() = runTest {
        val timer = timer()
        timer.start(10 * MINUTE)
        pass(MINUTE)
        assertFalse(timer.endedPlayback)
        timer.cancel()
        assertFalse(timer.endedPlayback)
    }

    @Test
    fun `a timer about to fire counts since the book can end in the same second`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(MINUTE - 1_000)
        assertNotNull(timer.state.value)
        assertTrue(timer.endedPlayback)
    }

    @Test
    fun `cancelling the timer after it stopped playback cancels the rewind`() = runTest {
        val timer = stopped()
        timer.cancel()
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.seeksBack.isEmpty())
    }

    @Test
    fun `a different book playing next is not rewound`() = runTest {
        stopped()
        audio.info.value = book("book2")
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.seeksBack.isEmpty())
    }

    @Test
    fun `a seek by hand after the stop cancels the rewind`() = runTest {
        stopped(position = 100_000)
        audio.position = 20_000
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.seeksBack.isEmpty())
    }

    @Test
    fun `a Play more than twelve hours later is not rewound`() = runTest {
        stopped()
        pass(13 * 60 * MINUTE)
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.seeksBack.isEmpty())
    }

    @Test
    fun `a short timer rewinds only the time it faded`() = runTest {
        stopped(length = 10_000)
        audio.isPlaying.value = true
        pass(1_000)
        assertEquals(1, audio.seeksBack.size)
        assertTrue(audio.seeksBack.single() in 9_000L..10_500L)
    }

    @Test
    fun `a timer extended in the fade rewinds only what faded since`() = runTest {
        val timer = timer()
        timer.start(MINUTE)
        pass(50_000)
        timer.extend(10_000)
        pass(MINUTE)
        assertEquals(1, audio.pauses)
        audio.isPlaying.value = true
        pass(1_000)
        assertTrue(audio.seeksBack.single() in 15_000L..25_000L)
    }

    @Test
    fun `with smart rewind on the same Play the rewinds add up once`() = runTest {
        stopped(position = 100_000)
        audio.position = audio.position!! - 5_000 // smart rewind, which runs inside the Play
        audio.isPlaying.value = true
        pass(1_000)
        assertEquals(listOf(30_000L), audio.seeksBack)
        assertEquals(65_000L, audio.position)
    }
}
