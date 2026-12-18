package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.media.MediaOverlayClip
import org.junit.After
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round 3 (a, b) and round 4 (c, N4, N8) through the real controller and service: narration's chapter offset survives a
 * service restart and never reaches an audiobook or read-aloud service; one reader owns the service it played in, and no
 * other reader's or idle reader's write reaches it.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NarrationOffsetOwnershipTest {

    private val made = mutableListOf<Pair<ExoPlayer, MediaLibrarySession>>()
    private val reader = Any()
    private val listener = object : Player.Listener {}

    /** A service as the app starts one: created, then handed to the controller (onCreate needs the app's Koin graph). */
    private fun MediaPlaybackController.startService(): MediaPlaybackService {
        val service = Robolectric.buildService(MediaPlaybackService::class.java).get()
        val player = ExoPlayer.Builder(service).build()
        val session = MediaLibrarySession.Builder(service, player, object : MediaLibrarySession.Callback {})
            .setId("narration-offset-${made.size}").build()
        made += player to session
        onServiceCreated(service, player, session)
        idle()
        return service
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @After
    fun release() {
        made.forEach { (player, session) ->
            session.release()
            player.release()
        }
    }

    @Test
    fun `media session Stop then Play retains a prepared car narration session on the stopped tracks`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        val raw = controller.currentPlayer!!
        raw.setMediaItem(MediaItem.fromUri("file:///chapter.m4a"))
        val headless = mockk<com.retro99.reader.ui.playback.auto.HeadlessPlaybackSession>(relaxed = true)
        io.mockk.every { headless.checkpointOnStop() } returns true
        val active = MediaPlaybackService::class.java.getDeclaredField("activeHeadlessSession").apply { isAccessible = true }
        active.set(service, headless)
        val remote = TtsSessionPlayer(raw, timelineProvider = { null }, seekRequester = {}, stopRequester = {
            service.stopCarPlayback()
            false
        })
        remote.stop()
        remote.prepare()
        remote.play()
        assertTrue(raw.playWhenReady)
        assertEquals(headless, active.get(service))
        io.mockk.verify(exactly = 1) { headless.checkpointOnStop() }
        io.mockk.verify(exactly = 0) { headless.close() }
    }

    @Test
    fun `phone narration and device voice checkpoint the car M4B before replacing its player tracks`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        val raw = controller.currentPlayer!!
        val host = com.retro99.reader.ui.audiobook.AndroidAudiobookPlaybackHost(controller, mockk(), mockk(), service)
        val offsets = mutableListOf<Long>()
        for (take in listOf<() -> Unit>(
            { controller.prepareForMediaOverlayPlayback(reader, listener) },
            { controller.prepareForTtsPlayback("Other", null, null) },
        )) {
            raw.setMediaItem(MediaItem.Builder().setUri("file:///book.m4b")
                .setTag(com.retro99.reader.ui.audiobook.AudiobookTrackTag).build(), 7_000L)
            host.saveWhileClosed { offsets.add(it.currentPositionMs) }
            take()
            raw.setMediaItem(MediaItem.fromUri("file:///phone.mp3"), 1_000L)
            controller.onServiceDestroyed()
            assertEquals(listOf(7_000L), offsets)
            offsets.clear()
            controller.onServiceCreated(service, raw, made.last().second)
        }
    }

    @Test
    fun `phone audiobook narration and TTS takeovers close the old headless saver`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        val active = MediaPlaybackService::class.java.getDeclaredField("activeHeadlessSession").apply { isAccessible = true }
        for (take in listOf<() -> Unit>(
            { controller.takeServiceFromNarration() },
            { controller.prepareForMediaOverlayPlayback(reader, listener) },
            { controller.prepareForTtsPlayback("Other", null, null) },
        )) {
            val headless = mockk<com.retro99.reader.ui.playback.auto.HeadlessPlaybackSession>(relaxed = true)
            active.set(service, headless)
            take()
            io.mockk.verify(exactly = 1) { headless.close() }
            assertNull(active.get(service))
        }
    }

    @Test
    fun `an audiobook screen does not attach to the same books car EPUB`() {
        val controller = MediaPlaybackController()
        controller.setCurrentPlayingBook("server", "paired", BookType.READALOUD)
        val service = controller.startService()
        val host = com.retro99.reader.ui.audiobook.AndroidAudiobookPlaybackHost(controller, mockk(), mockk(), service)
        controller.currentPlayer!!.setMediaItem(MediaItem.fromUri("file:///chapter.m4a"))
        assertNull(host.playerFor("paired"))
        assertNull(host.currentBook)
    }

    @Test
    fun `text progression counts a sentence split between audio files once`() {
        val controller = MediaPlaybackController()
        controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        val chapter = Url("OEBPS/Text/ch2.xhtml")!!
        val firstFile = Url("OEBPS/Audio/ch2-a.mp3")!!
        val secondFile = Url("OEBPS/Audio/ch2-b.mp3")!!
        controller.setChapterClips(
            reader,
            listOf(
                MediaOverlayClip(chapter, "first", firstFile, 18.125, 22.0),
                MediaOverlayClip(chapter, "first", secondFile, 0.0, 4.0),
                MediaOverlayClip(chapter, "second", secondFile, 4.0, 8.0),
            ),
        )

        assertEquals(18_125L, controller.findPositionForProgression(0.4))
        assertEquals(4_000L, controller.findPositionForProgression(0.6))
    }

    @Test
    fun `Play after the service died in ch2 starts in ch2's audio`() {
        val controller = MediaPlaybackController()
        controller.setChapterStartOffset(reader, 38_019L) // ch2 prepared, 38019 into the shared file
        controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        controller.onServiceDestroyed() // Stop: stopSelf
        assertEquals(41_034L, controller.normalizedToRawPosition(reader, 3_015L), "chapter time sent as file time (ch1's audio)")
        val second = controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        assertEquals(38_019L, second.normalizedToRawPosition(0L), "the restarted service lost the chapter's offset")
    }

    @Test
    fun `an audiobook or read-aloud service started after narration gets no offset and no seek`() {
        val controller = MediaPlaybackController()
        controller.setChapterStartOffset(reader, 38_019L)
        controller.setInitialPosition(reader, 3_015L)
        controller.narrationBookClosed(reader, listener)
        val service = controller.startService() // the audiobook host or read-aloud starts it
        assertEquals(0L, service.normalizedToRawPosition(0L), "narration's offset leaked")
        assertEquals(0L, service.currentPosition.value, "narration's seek leaked")
    }

    @Test
    fun `a service started by another kind of playback gets nothing even while a narration reader is open`() {
        val controller = MediaPlaybackController()
        controller.setChapterStartOffset(reader, 38_019L)
        controller.setInitialPosition(reader, 3_015L)
        val service = controller.startService()
        assertEquals(0L, service.normalizedToRawPosition(0L))
        assertEquals(0L, service.currentPosition.value)
    }

    @Test
    fun `a closed narration book leaves nothing for the next narration book`() {
        val controller = MediaPlaybackController()
        controller.setChapterStartOffset(reader, 38_019L)
        controller.setInitialPosition(reader, 3_015L)
        controller.narrationBookClosed(reader, listener)
        val next = Any()
        assertEquals(3_015L, controller.normalizedToRawPosition(next, 3_015L))
        val service = controller.startService()
        controller.prepareForMediaOverlayPlayback(next, listener)
        assertEquals(0L, service.normalizedToRawPosition(0L))
        assertEquals(0L, service.currentPosition.value)
    }

    @Test
    fun `an audiobook taking a service narration used clears the chapter offset`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        controller.setChapterStartOffset(reader, 38_019L)
        controller.takeServiceFromNarration()
        assertEquals(0L, service.normalizedToRawPosition(0L))
    }

    @Test
    fun `a reader reopened on playing narration keeps the chapter's offset after the service stops`() {
        val controller = MediaPlaybackController()
        controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        controller.setChapterStartOffset(reader, 38_019L)
        controller.narrationBookClosed(reader, listener) // left the reader, narration plays on
        val reopened = Any()
        controller.reconnectNarration(reopened, listener) // the reader reconnects
        controller.onServiceDestroyed() // then Stop
        assertEquals(41_034L, controller.normalizedToRawPosition(reopened, 3_015L))
    }

    @Test
    fun `an audiobook plays and a narration reader opens idle - nothing of narration reaches the service`() {
        // QA-BUG-0260, with the reader's own now-playing and notification writes (MediaSessionManager).
        val controller = MediaPlaybackController()
        // AndroidAudiobookPlaybackHost.start. Its book is set before the service here: the service's own updateMetadata
        // needs the app's Koin graph, which this test has not got.
        controller.setCurrentPlayingBook("server", "audiobook-1", BookType.AUDIOBOOK, bookTitle = "The Audiobook")
        val service = controller.startService()
        controller.takeServiceFromNarration()

        // The narration reader opens (MediaOverlayPlayer.init, then prepareChapterDuration and the controller's idle bar).
        val labels = MediaSessionManager(controller)
        labels.setBookInfo(reader, "server", "narrated-1", BookType.READALOUD)
        labels.updateMetadata(reader, "The Narrated Book", "Chapter 2")
        val audio = Url("OEBPS/Audio/book.mp3")!!
        controller.setChapterClips(reader, listOf(MediaOverlayClip(Url("OEBPS/Text/ch2.xhtml")!!, "c2s1", audio, 38.019, 42.0)))
        controller.setCurrentAudioHref(reader, audio)
        controller.setTotalDuration(reader, 37_571L)
        controller.setChapterStartOffset(reader, 38_019L)
        controller.setInitialPosition(reader, 3_015L)
        controller.updatePositionForFragment(reader, "c2s1")
        idle()

        assertEquals(emptyList(), service.getChapterClips(), "narration's clips reached the audiobook's service")
        assertNull(service.totalDuration.value, "narration's chapter length reached the audiobook's service")
        assertEquals(0L, service.normalizedToRawPosition(0L), "narration's offset reached the audiobook's service")
        assertEquals(0L, service.currentPosition.value, "narration's seek reached the audiobook's service")
        assertEquals("audiobook-1", controller.currentPlayingBook?.bookUuid, "the mini player now shows the narration book")
        assertTrue(service.buildCurrentMetadata().albumTitle.toString() != "The Narrated Book", "the notification shows the narration book")
        assertEquals(0L, controller.normalizedPosition.value, "the audiobook's bar shows narration's place")
        assertNull(controller.narrationPlayer(reader), "the narration reader may seek the audiobook's player")
    }

    @Test
    fun `read-aloud taking the service ends narration's ownership`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        controller.prepareForTtsPlayback("Blue Book", "Chapter 1", null)
        controller.setChapterStartOffset(reader, 38_019L)
        controller.setInitialPosition(reader, 3_015L)
        assertEquals(0L, service.normalizedToRawPosition(0L))
        assertEquals(0L, service.currentPosition.value)
        assertNull(controller.narrationPlayer(reader))
    }

    @Test
    fun `only the reader that played writes into the service and another reader's close changes nothing`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        controller.setChapterStartOffset(reader, 38_019L)
        controller.prepareForMediaOverlayPlayback(reader, listener)
        val other = Any() // a second reader opened over the first, another book
        controller.setChapterStartOffset(other, 75_586L)
        controller.setInitialPosition(other, 1_000L)
        controller.narrationBookClosed(other, listener)
        assertEquals(38_019L, service.normalizedToRawPosition(0L))
        assertEquals(0L, service.currentPosition.value)
        assertEquals(41_034L, controller.normalizedToRawPosition(reader, 3_015L), "the other reader's close cleared this one's chapter")
        assertNotNull(controller.narrationPlayer(reader))
        assertNull(controller.narrationPlayer(other))
    }

    @Test
    fun `narration's Play registers its track listener on the player of the service it started`() {
        // QA-BUG-0256: the listener was added only at init with a player already there and at reconnect, so a
        // chapter spanning files never followed the player's own move to its next file after Play started the service.
        val controller = MediaPlaybackController()
        controller.startService()
        val reasons = mutableListOf<Int>()
        val tracks = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { reasons += reason }
        }
        controller.prepareForMediaOverlayPlayback(reader, tracks)
        controller.prepareForMediaOverlayPlayback(reader, tracks) // every Play claims: one registration only
        controller.currentPlayer!!.setMediaItem(MediaItem.fromUri("file:///nothing/ch1.mp3"))
        idle()
        assertEquals(listOf(Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED), reasons)
        controller.narrationBookClosed(reader, tracks)
        controller.currentPlayer!!.setMediaItem(MediaItem.fromUri("file:///nothing/ch2.mp3"))
        idle()
        assertTrue(reasons.size == 1, "the closed reader's listener still hears the player")
    }

    @Test
    fun `the notification drops chapter Previous and Next while narration plays with no reader and offers them again`() {
        // QA-BUG-0253: with the reader closed, nothing listens to the chapter requests.
        val controller = MediaPlaybackController()
        val service = controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        assertTrue(service.offersChapterNavigation)
        controller.narrationBookClosed(reader, listener)
        assertFalse(service.offersChapterNavigation, "a dead Next/Previous in the notification")
        controller.reconnectNarration(Any(), listener)
        assertTrue(service.offersChapterNavigation)
        controller.narrationBookClosed(Any(), listener) // another reader's close changes nothing
        assertTrue(service.offersChapterNavigation)
    }

    @Test
    fun `an audiobook or read-aloud taking the service after an orphaned narration offers its own Previous and Next`() {
        val controller = MediaPlaybackController()
        val service = controller.startService()
        controller.prepareForMediaOverlayPlayback(reader, listener)
        controller.narrationBookClosed(reader, listener)
        controller.takeServiceFromNarration()
        assertTrue(service.offersChapterNavigation)
        controller.onServiceDestroyed()
        val next = controller.startService()
        assertTrue(next.offersChapterNavigation)
    }
}
