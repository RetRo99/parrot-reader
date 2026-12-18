package com.retro99.reader.ui.audio

import com.retro99.reader.ui.bridge.FakeEpubReaderBridge
import com.retro99.reader.ui.bridge.PlaybackState
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.publication.EpubPublication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/** Narration on iPhone and web, as Android's AndroidAudioController and MediaOverlayPlayer. */
class IosAudioControllerTest {
    private val bridge = FakeEpubReaderBridge().apply { mediaOverlays = true }
    private val nowPlaying = IosNowPlayingProvider()
    private val controller = IosAudioController(
        EpubPublication(bridge, "local", "book-1"),
        InitialAudioPosition(positionMs = 1_000L, href = "ch1.xhtml"),
        nowPlaying,
    )

    private fun page(progression: Double) = LocatorState("ch1.xhtml", "application/xhtml+xml", null, progression, null, null, null)

    private fun playThenPause() {
        controller.togglePlayback()
        bridge.onPlaybackState!!(PlaybackState(isPlaying = true, currentPositionMs = 2_000L, durationMs = 60_000L))
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 3_000L, durationMs = 60_000L))
    }

    @Test
    fun `a page turned while narration is paused keeps the recorded place`() {
        controller.onBookLocationChanged(page(0.1), "s1")
        playThenPause()
        bridge.calls.clear()
        controller.onBookLocationChanged(page(0.4), "s9")
        controller.togglePlayback()
        assertEquals(listOf("resume"), bridge.calls)
    }

    @Test
    fun `a paused skip back that moves the page keeps its place for the next play`() {
        controller.onBookLocationChanged(page(0.4), "s9")
        playThenPause()
        bridge.calls.clear()
        controller.skipBackward()
        controller.onBookLocationChanged(page(0.1), "s1") // narration lit the sentence on the page before
        controller.togglePlayback()
        assertEquals(listOf("skipBackward", "resume"), bridge.calls)
    }

    @Test
    fun `play after an end of chapter pause starts the next chapter from its start`() {
        playThenPause()
        controller.pausedAtChapterEnd("ch2.xhtml")
        bridge.calls.clear()
        controller.togglePlayback()
        assertEquals(listOf("playFrom  ch2.xhtml"), bridge.calls)
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 5_000L, durationMs = 60_000L))
        bridge.calls.clear()
        controller.togglePlayback()
        assertEquals(listOf("resume"), bridge.calls)
    }

    @Test
    fun `an end of chapter pause stops the player and shows the next chapter start`() {
        playThenPause()
        bridge.calls.clear()
        controller.pausedAtChapterEnd("ch2.xhtml")
        assertEquals(listOf("cue ch2.xhtml"), bridge.calls)
    }

    @Test
    fun `play after a cued end of chapter pause resumes the cued chapter where a skip left it`() {
        bridge.cues = true
        playThenPause()
        controller.pausedAtChapterEnd("ch2.xhtml")
        controller.onBookLocationChanged(LocatorState("ch2.xhtml", "application/xhtml+xml", null, 0.0, null, null, null), "c2s1")
        bridge.calls.clear()
        controller.skipForward()
        controller.togglePlayback()
        assertEquals(listOf("skipForward", "resume"), bridge.calls)
    }

    @Test
    fun `a reading turn during an end of chapter pause keeps the cued start`() {
        playThenPause()
        controller.pausedAtChapterEnd("ch2.xhtml")
        controller.onBookLocationChanged(LocatorState("ch2.xhtml", "application/xhtml+xml", null, 0.0, null, null, null), "c2s1")
        controller.onBookLocationChanged(page(0.4), "s9")
        bridge.calls.clear()
        controller.togglePlayback()
        assertEquals(listOf("playFrom  ch2.xhtml"), bridge.calls)
    }

    @Test
    fun `the player getting ready keeps the saved place for a skip and play`() {
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 0L, durationMs = 60_000L))
        controller.skipForward()
        controller.togglePlayback()
        assertEquals(listOf("play 11000"), bridge.calls)
    }

    @Test
    fun `with no saved place a paused move before the first play reaches the bar`() {
        val noPlace = IosAudioController(EpubPublication(bridge, "local", "book-1"), InitialAudioPosition(positionMs = null, href = null), nowPlaying)
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 5_000L, durationMs = 60_000L))
        noPlace.togglePlayback()
        assertEquals(listOf("play 5000"), bridge.calls)
    }

    @Test
    fun `skips before the first play move where play starts`() {
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 0L, durationMs = 60_000L))
        controller.skipForward()
        controller.skipBackward()
        controller.skipBackward()
        controller.togglePlayback()
        assertEquals(listOf("play 0"), bridge.calls)
    }

    @Test
    fun `a skip before the first play stops at the chapter end`() {
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 0L, durationMs = 10_000L))
        controller.skipForward()
        controller.togglePlayback()
        assertEquals(listOf("play 10000"), bridge.calls)
    }

    /** QA-BUG-0108 round 2: a stored narration time is chapter time everywhere; the controller passes it on unchanged. */
    @Test
    fun `the saved place plays as the chapter time it was saved as`() {
        controller.togglePlayback()
        assertEquals(listOf("play 1000"), bridge.calls)
    }

    @Test
    fun `before narration first plays the saved place stays`() {
        controller.onBookLocationChanged(page(0.4), "s9")
        assertEquals(emptyList(), bridge.calls.filter { it.startsWith("moveTo") })
    }

    @Test
    fun `closing and reopening the reader preserves a paused narration`() {
        controller.setNowPlayingInfo("book-1", "Book", null)
        playThenPause()
        controller.close()
        assertNotNull(nowPlaying.nowPlayingInfo.value)
        assertFalse(nowPlaying.isPlaying.value)

        val reopened = IosAudioController(
            EpubPublication(bridge, "local", "book-1"),
            InitialAudioPosition(positionMs = 1_000L, href = "ch1.xhtml"),
            nowPlaying,
        )
        bridge.calls.clear()
        reopened.togglePlayback()
        assertEquals(listOf("resume"), bridge.calls)
    }

    @Test
    fun `closing the reader leaves read aloud under the mini player`() {
        nowPlaying.readAloud = object : com.retro99.reader.ui.audiobook.AudiobookRemoteCommands {
            override fun play() = Unit
            override fun pause() = Unit
            override fun skipForward() = Unit
            override fun skipBackward() = Unit
            override fun nextTrack() = Unit
            override fun previousTrack() = Unit
        }
        nowPlaying.updateNowPlayingInfo(NowPlayingInfo("local", "book-1", BookType.EBOOK, "Book", null))
        controller.close()
        assertNotNull(nowPlaying.nowPlayingInfo.value)
    }

    @Test
    fun `closing the reader leaves a playing narration under the mini player`() {
        controller.setNowPlayingInfo("book-1", "Book", null)
        controller.togglePlayback()
        bridge.onPlaybackState!!(PlaybackState(isPlaying = true, currentPositionMs = 2_000L, durationMs = 60_000L))
        controller.close()
        assertNotNull(nowPlaying.nowPlayingInfo.value)
    }
}
