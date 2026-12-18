package com.retro99.reader.ui.tts

import com.retro99.reader.ui.audiobook.AudiobookRemoteCommands
import com.retro99.reader.ui.playback.NowPlayingOwnership
import com.retro99.reader.ui.playback.NowPlayingOwnership.Owner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** RA-20: read aloud's lock screen on iPhone, as Android's: cover, chapter time, chapter scrubbing. */
@OptIn(ExperimentalCoroutinesApi::class)
class IosReadAloudMediaSessionTest {
    private class FakeNowPlaying : ReadAloudNowPlaying {
        var commands: AudiobookRemoteCommands? = null
        var artwork: NSData? = null
        val updates = mutableListOf<Triple<Double, Double, Double>>()

        override fun show(title: String, artist: String, commands: ReadAloudRemoteCommands) {
            this.commands = commands
        }
        override fun showArtwork(image: NSData) {
            artwork = image
        }
        override fun update(durationSeconds: Double, elapsedSeconds: Double, rate: Double) {
            updates += Triple(durationSeconds, elapsedSeconds, rate)
        }
        var clears = 0
        override fun clear() {
            clears++
        }
    }

    private val nowPlaying = FakeNowPlaying()
    private val ownership = NowPlayingOwnership()
    private val session = IosReadAloudMediaSession(nowPlaying = { nowPlaying }, ownership = ownership)

    // Sentences of 2 s, 3 s and 5 s: a 10 s chapter.
    private val timeline = TtsChapterTimeline.fromDurations(listOf(2_000L, 3_000L, 5_000L))

    @Test
    fun `the cover goes to the lock screen when the book has one`() {
        session.prepare("Book", "Chapter 1", byteArrayOf(1, 2, 3))

        assertEquals(3uL, assertNotNull(nowPlaying.artwork).length)
    }

    @Test
    fun `no cover leaves the lock screen without artwork`() {
        session.prepare("Book", "Chapter 1", null)

        assertNull(nowPlaying.artwork)
    }

    @Test
    fun `the lock screen shows the chapter's duration and the place in the chapter and not in the sentence`() {
        session.prepare("Book", "Chapter 1", null)
        session.updateTimeline(timeline, sentenceIndex = 2)

        // No player yet: the start of sentence 3 is 5 s into the 10 s chapter, paused (rate 0).
        assertEquals(Triple(10.0, 5.0, 0.0), nowPlaying.updates.last())
    }

    @Test
    fun `a Stop from the media controls reaches stopRequests for QA-BUG-1201`() = runTest {
        session.prepare("Book", "Chapter 1", null)
        val stops = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            session.stopRequests.collect { stops += it }
        }

        (nowPlaying.commands as ReadAloudRemoteCommands).requestStop()

        assertEquals(1, stops.size)
    }

    @Test
    fun `dragging the lock screen scrubber asks for that place in the chapter and the sentence holding it`() = runTest {
        val requests = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            session.chapterPositionRequests.collect { requests += it }
        }
        session.prepare("Book", "Chapter 1", null)
        session.updateTimeline(timeline, sentenceIndex = 0)

        session.seekTo(6.5)

        assertEquals(listOf(6_500L), requests)
        // The engine's seek (the in-app chapter scrubber's) lands in sentence 3, 30% in.
        val target = timeline.locate(requests.single())
        assertEquals(2, target.sentenceIndex)
        assertEquals(0.3, target.sentenceProgress, 0.001)
    }

    @Test
    fun `stopping read aloud clears the lock screen it owns`() {
        session.prepare("Book", "Chapter 1", null)

        session.stop()

        assertEquals(1, nowPlaying.clears)
    }

    @Test
    fun `stopping read aloud leaves the lock screen an audiobook took after it for QA-BUG-1206`() {
        session.prepare("Book", "Chapter 1", null)
        ownership.claim(Owner.AUDIOBOOK)

        session.stop()

        assertEquals(0, nowPlaying.clears)
    }

    @Test
    fun `read aloud no longer overwrites the lock screen once an audiobook owns it`() {
        session.prepare("Book", "Chapter 1", null)
        ownership.claim(Owner.AUDIOBOOK)
        val before = nowPlaying.updates.size

        session.updateTimeline(timeline, sentenceIndex = 1)

        assertEquals(before, nowPlaying.updates.size)
    }
}
