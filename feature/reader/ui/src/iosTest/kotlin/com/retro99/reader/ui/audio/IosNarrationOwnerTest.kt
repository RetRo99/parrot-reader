package com.retro99.reader.ui.audio

import com.retro99.reader.ui.bridge.FakeEpubReaderBridge
import com.retro99.reader.ui.bridge.PlaybackState
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.publication.EpubPublication
import org.koin.core.context.stopKoin
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosNarrationOwnerTest {
    private val bridge = FakeEpubReaderBridge().apply { mediaOverlays = true }
    private val provider = IosNowPlayingProvider()

    @BeforeTest
    fun startKoin() {
        KoinPlatform.startKoin(emptyList(), Level.NONE)
    }

    @AfterTest
    fun closeKoin() = stopKoin()

    private fun narration(book: String = "book") = IosAudioController(
        EpubPublication(bridge, "local", book, filePath = "$book.epub"),
        InitialAudioPosition(positionMs = null, href = null),
        provider,
    )

    @Test
    fun `native iPhone reports the owner of a hidden narration start`() {
        val controller = narration()
        controller.startingFor(71L) { controller.togglePlayback() }
        bridge.onPlaybackState!!(PlaybackState(isPlaying = true, currentPositionMs = 100L, durationMs = 1_000L))

        assertEquals(71L, provider.playbackOwner, "the live narrator lost its request owner")
        assertTrue(provider.keepsMediaOwner)
    }

    @Test
    fun `a cancelled hidden narration start cannot play after its preparation`() {
        bridge.deferMediaOverlayPreparation = true
        val controller = narration()
        controller.startingFor(71L) { controller.togglePlayback() }
        assertTrue(bridge.calls.isEmpty())
        provider.revokePlayback(71L)
        bridge.finishMediaOverlayPreparation()

        assertEquals(emptyList(), bridge.calls.filter { it.startsWith("play") }, "the revoked start reached native Play")
    }

    @Test
    fun `revoking the owner of a live narration pauses that playback`() {
        val controller = narration()
        controller.startingFor(71L) { controller.togglePlayback() }
        bridge.onPlaybackState!!(PlaybackState(isPlaying = true, currentPositionMs = 100L, durationMs = 1_000L))
        bridge.calls.clear()

        provider.revokePlayback(71L)

        assertEquals(listOf("pause"), bridge.calls)
    }

    @Test
    fun `a normal Pause retains the owner and manual resume takes it for the user`() {
        val controller = narration()
        controller.startingFor(71L) { controller.togglePlayback() }
        bridge.onPlaybackState!!(PlaybackState(isPlaying = true, currentPositionMs = 100L, durationMs = 1_000L))
        controller.togglePlayback()
        bridge.onPlaybackState!!(PlaybackState(isPlaying = false, currentPositionMs = 120L, durationMs = 1_000L))
        assertEquals(71L, provider.playbackOwner)

        bridge.calls.clear()
        controller.togglePlayback()
        assertNull(provider.playbackOwner)
        provider.revokePlayback(71L)
        assertEquals(listOf("resume"), bridge.calls)
    }

    @Test
    fun `a continuation cannot replace a newer narration owner`() {
        val controller = narration()
        controller.startingFor(71L) { controller.togglePlayback() }
        val continuation = controller.captureChapterContinuation()
        continuation("ch2.xhtml")
        assertEquals(71L, provider.playbackOwner)
        assertEquals("playFrom  ch2.xhtml", bridge.calls.last())

        // A new explicit sentence Play supersedes the captured continuation.
        controller.playFromFragment("s1", "ch1.xhtml")
        bridge.calls.clear()
        continuation("ch3.xhtml")
        provider.revokePlayback(71L)
        assertNull(provider.playbackOwner)
        assertEquals(emptyList(), bridge.calls)
    }

    @Test
    fun `a superseded deferred start cannot reach native Play or stop the newer owner`() {
        bridge.deferMediaOverlayPreparation = true
        val controller = narration()
        controller.startingFor(71L) { controller.togglePlayback() }
        controller.startingFor(72L) { controller.playFromFragment("s2", "ch2.xhtml") }
        bridge.finishMediaOverlayPreparation()
        provider.revokePlayback(71L)

        assertEquals(listOf("playFrom s2 ch2.xhtml"), bridge.calls)
        assertEquals(72L, provider.playbackOwner)
    }

    @Test
    fun `same narration reopened in a visible reader keeps Pause and Stop`() {
        val hidden = narration()
        hidden.startingFor(71L) { hidden.togglePlayback() }
        val live = PlaybackState(isPlaying = true, currentPositionMs = 100L, durationMs = 1_000L)
        bridge.onPlaybackState!!(live)
        hidden.close()

        val visible = narration()
        bridge.onPlaybackState!!(live)
        bridge.calls.clear()
        visible.pauseAudio()
        assertEquals(listOf("pause"), bridge.calls, "the reopened reader must pause the actual native player")

        bridge.calls.clear()
        hidden.stopAudio()
        assertEquals(emptyList(), bridge.calls, "the closed reader can no longer stop the attached player")
        visible.stopAudio()
        assertEquals(listOf("pause"), bridge.calls)
        assertNull(provider.playbackOwner)
    }

    @Test
    fun `a different book on the shared bridge cannot attach the current narrator`() {
        val hidden = narration()
        hidden.startingFor(71L) { hidden.togglePlayback() }
        val live = PlaybackState(isPlaying = true, currentPositionMs = 100L, durationMs = 1_000L)
        bridge.onPlaybackState!!(live)
        hidden.close()

        val other = narration("different")
        bridge.onPlaybackState!!(live)
        bridge.calls.clear()
        other.pauseAudio()
        other.stopAudio()
        assertEquals(emptyList(), bridge.calls)
        assertEquals(71L, provider.playbackOwner)
    }
    @Test
    fun `closing a visible reader clears its prepared narration before Play`() {
        val visible = narration()
        visible.setNowPlayingInfo("book", "Narrated book", null)
        assertEquals("book", provider.nowPlayingInfo.value?.bookUuid)

        visible.close()

        assertNull(provider.nowPlayingInfo.value)
    }

    @Test
    fun `closing an older reader preserves a newer prepared narration`() {
        val previous = narration()
        val visible = narration()
        previous.setNowPlayingInfo("book", "Narrated book", null)
        visible.setNowPlayingInfo("book", "Narrated book", null)

        previous.close()

        assertEquals("book", provider.nowPlayingInfo.value?.bookUuid)
        visible.close()
        assertNull(provider.nowPlayingInfo.value)
    }

}
