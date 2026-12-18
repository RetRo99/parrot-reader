package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.retro99.books.domain.model.BookType
import com.retro99.epub.api.SmilClip
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.media.MediaOverlayPlayer
import com.retro99.reader.ui.media.smil.SmilLoadingManager
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.reader.ui.navigator.AndroidAudioController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.NarrationController
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.reader.ReaderSyncCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NarrationStartRaceTest {
    private val controller = MediaPlaybackController()
    private val firstChapter = "chapter-1.xhtml"
    private val secondChapter = "chapter-2.xhtml"

    @Test
    fun `second reader Play keeps the first narration start while audio is still being prepared`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val publication = mockk<EpubPublication>(relaxed = true)
        every { publication.publication } returns mockk(relaxed = true)
        coEvery { publication.cover() } returns null
        val smil = mockk<SmilLoadingManager>(relaxed = true)
        coEvery { smil.getClipsForChapter(firstChapter) } returns emptyList()
        coEvery { smil.findNextChapterWithAudio(firstChapter) } returns null
        var waitingForAudio = false
        coEvery { smil.findChapterWithAudio(firstChapter) } coAnswers {
            waitingForAudio = true
            awaitCancellation()
        }
        val permission = mockk<NotificationPermissionHandler>()
        every { permission.denialState } returns MutableStateFlow(PermissionDenialState.None)
        val player = MediaOverlayPlayer(
            publication,
            mockk(relaxed = true),
            smil,
            permission,
            controller,
            mockk(relaxed = true),
            mockk(relaxed = true),
        )
        val reader = AndroidAudioController(publication, player, controller, InitialAudioPosition(null, firstChapter))
        try {
            runCurrent()
            reader.togglePlayback()
            runCurrent()
            assertTrue(waitingForAudio, "the first Play must reach the suspended SMIL lookup")
            val first = assertNotNull(controller.currentStartTicket(player))

            reader.togglePlayback()
            runCurrent()

            assertTrue(controller.mayStart(first), "the second Play discarded the only queued start")
        } finally {
            reader.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `a chapter hand-over waiting for its page cannot borrow a newer playback ticket`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val player = mockk<MediaOverlayPlayer>(relaxed = true)
        val reader = AndroidAudioController(mockk(relaxed = true), player, controller, InitialAudioPosition(null, firstChapter))
        val page = MutableStateFlow(locator(firstChapter))
        val completed = MutableSharedFlow<String>()
        val book = mockk<BookController>(relaxed = true)
        every { book.currentLocator } returns page
        every { book.sentenceDoubleTapEvents } returns emptyFlow()
        coEvery { book.readingOrderHrefs() } returns listOf(firstChapter, secondChapter)
        val narration = object : NarrationController by reader {
            override val chapterCompleted = completed
        }
        val sync = ReaderSyncCoordinator(book)
        try {
            controller.takePlayback(7L, player)
            sync.startNarration(backgroundScope, narration)
            runCurrent()
            completed.emit(firstChapter)
            runCurrent()
            assertTrue(sync.isHandingOverChapter)
            verify(exactly = 1) { book.goToChapter(secondChapter) }

            controller.takeServiceFromNarration()
            val newer = assertNotNull(controller.takePlayback(null))
            controller.setCurrentPlayingBook("test", "B", BookType.READALOUD)
            page.value = locator(secondChapter)
            runCurrent()

            assertFalse(sync.isHandingOverChapter)
            assertTrue(controller.mayStart(newer))
            assertEquals("B", controller.nowPlayingBook.value?.bookUuid)
            verify(exactly = 0) { player.play(any(), "", null, null, any()) }
        } finally {
            sync.close()
            reader.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `a chapter completion delivered after another playback took the service cannot restart the old reader`() {
        val service = Robolectric.buildService(MediaPlaybackService::class.java).get()
        val exoPlayer = mockk<ExoPlayer>(relaxed = true)
        val session = mockk<MediaLibrarySession>(relaxed = true)
        val player = mockk<MediaOverlayPlayer>(relaxed = true)
        val reader = AndroidAudioController(mockk(relaxed = true), player, controller, InitialAudioPosition(null, firstChapter))
        try {
            controller.onServiceCreated(service, exoPlayer, session)
            controller.takePlayback(7L, player)
            controller.prepareForMediaOverlayPlayback(player, object : Player.Listener {})
            assertFalse(controller.serviceHeldByOther(player))

            controller.takeServiceFromNarration()
            val newer = assertNotNull(controller.takePlayback(null))
            assertTrue(controller.serviceHeldByOther(player))
            reader.continueToChapter(secondChapter)

            assertTrue(controller.mayStart(newer))
            verify(exactly = 0) { player.play(any(), "", null, null, any()) }
        } finally {
            reader.close()
            controller.onServiceDestroyed()
        }
    }

    @Test
    fun `an old chapter completion cannot borrow a new readers start without a service`() {
        earlierWriterCannotUseNewStart(previouslyBound = false)
    }

    @Test
    fun `an old chapter completion cannot borrow a new readers start while the old service is still bound`() {
        earlierWriterCannotUseNewStart(previouslyBound = true)
    }

    @Test
    fun `a reopened reader cannot adopt a generic new playback ticket`() {
        reopenNarrationAfterClose(anotherPlaybackStarted = true)
    }

    @Test
    fun `reopening the same active narration keeps its chapter hand-over`() {
        reopenNarrationAfterClose(anotherPlaybackStarted = false)
    }

    @Test
    fun `mini player speed survives reopening recorded narration and starting the next chapter`() {
        val raw = mockk<ExoPlayer>(relaxed = true)
        val original = Any()
        val reopened = Any()
        val listener = object : Player.Listener {}
        try {
            bindService(raw)
            controller.prepareForMediaOverlayPlayback(original, listener)
            controller.setCurrentPlayingBook("server", "book", BookType.READALOUD, narrationWriter = original)
            controller.narrationBookClosed(original, listener)

            val session = ListeningSession("server", "book", BookType.READALOUD, ListeningSource.Narration)
            assertTrue(controller.setListeningSpeed(session, 1.5f))
            verify(exactly = 1) { raw.playbackParameters = PlaybackParameters(1.5f) }
            assertFalse(controller.setListeningSpeed(session.copy(bookUuid = "another"), 2f))

            controller.reconnectNarration(reopened, listener)
            controller.prepareForMediaOverlayPlayback(reopened, listener)

            verify(exactly = 2) { raw.playbackParameters = PlaybackParameters(1.5f) }
        } finally {
            controller.onServiceDestroyed()
        }
    }

    @Test
    fun `mini player chapter timer follows recorded narration back into the reader`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val completion = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val raw = mockk<ExoPlayer>(relaxed = true)
        val original = Any()
        val writer = mockk<MediaOverlayPlayer>(relaxed = true)
        val listener = object : Player.Listener {}
        val provider = AndroidNowPlayingProvider(controller, ReadAloudPlayback { })
        val reader = AndroidAudioController(mockk(relaxed = true), writer, controller, InitialAudioPosition(null, firstChapter))
        try {
            bindService(raw, chapterAudioCompleted = completion)
            controller.prepareForMediaOverlayPlayback(original, listener)
            controller.setCurrentPlayingBook("server", "book", BookType.READALOUD, narrationWriter = original)
            controller.narrationBookClosed(original, listener)
            runCurrent()

            var providerTakes = 0
            val session = assertNotNull(provider.nowPlayingInfo.value).listeningSession
            fun armTimer() {
                assertTrue(provider.armChapterSleepTimer(session) {
                    providerTakes++
                    true
                })
            }
            armTimer()
            controller.reconnectNarration(writer, listener)
            reader.onBookLocationChanged(locator(firstChapter), null, narrationOnPage = false)
            val readerCompletions = mutableListOf<String>()
            backgroundScope.launch { reader.chapterAudioCompleted.collect { readerCompletions += it } }
            runCurrent()

            completion.emit(Unit)
            runCurrent()

            assertEquals(listOf(firstChapter), readerCompletions)
            assertEquals(0, providerTakes, "the reader must be able to take the timer itself")
            verify(exactly = 0) { raw.pause() }

            controller.narrationBookClosed(writer, listener)
            armTimer()
            completion.emit(Unit)
            runCurrent()

            assertEquals(listOf(firstChapter), readerCompletions)
            assertEquals(1, providerTakes)
            verify(exactly = 1) { raw.pause() }
        } finally {
            reader.close()
            controller.onServiceDestroyed()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private fun reopenNarrationAfterClose(anotherPlaybackStarted: Boolean) {
        val original = mockk<MediaOverlayPlayer>(relaxed = true)
        val reopened = mockk<MediaOverlayPlayer>(relaxed = true)
        val listener = object : Player.Listener {}
        val reader = AndroidAudioController(mockk(relaxed = true), reopened, controller, InitialAudioPosition(null, firstChapter))
        try {
            bindService(mockk(relaxed = true))
            val ticket = assertNotNull(controller.takePlayback(7L, original))
            controller.prepareForMediaOverlayPlayback(original, listener)
            controller.playPreparedNarration(original, ticket)
            controller.narrationBookClosed(original, listener)
            if (anotherPlaybackStarted) {
                controller.takeServiceFromNarration()
                controller.takePlayback(null)
            }

            controller.reconnectNarration(reopened, listener)
            reader.continueToChapter(secondChapter)

            verify(exactly = if (anotherPlaybackStarted) 0 else 1) { reopened.play(any(), "", null, null, any()) }
            assertEquals(if (anotherPlaybackStarted) null else 7L, controller.playbackOwner)
        } finally {
            reader.close()
            controller.onServiceDestroyed()
        }
    }

    private fun earlierWriterCannotUseNewStart(previouslyBound: Boolean) {
        val earlier = mockk<MediaOverlayPlayer>(relaxed = true)
        val later = mockk<MediaOverlayPlayer>(relaxed = true)
        val earlierReader = AndroidAudioController(mockk(relaxed = true), earlier, controller, InitialAudioPosition(null, firstChapter))
        val laterReader = AndroidAudioController(mockk(relaxed = true), later, controller, InitialAudioPosition(null, firstChapter))
        try {
            earlierReader.startingFor(7L) { earlierReader.playFromFragment("old", firstChapter) }
            if (previouslyBound) {
                bindService(mockk(relaxed = true))
                controller.prepareForMediaOverlayPlayback(earlier, object : Player.Listener {})
                assertFalse(controller.serviceHeldByOther(earlier))
            }
            laterReader.playFromFragment("new", firstChapter)
            verify(exactly = 1) { later.play(any(), "new", null, null, any()) }

            earlierReader.continueToChapter(secondChapter)

            verify(exactly = 0) { earlier.play(any(), "", null, null, any()) }
        } finally {
            earlierReader.close()
            laterReader.close()
            if (previouslyBound) controller.onServiceDestroyed()
        }
    }

    @Test
    fun `Play retries narration after remote Stop with an empty queue and a suspended chapter load`() = runTest {
        withPreparingChapter {
            remote.stop()
            reader.togglePlayback()
            runCurrent()

            assertEquals(2, requests, "Play did not restart the same reader after remote Stop")
            complete()
            runCurrent()
            assertTrue(raw.playWhenReady)
        }
    }

    @Test
    fun `Play retries after Stop while the reader is still waiting to enqueue narration`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val player = mockk<MediaOverlayPlayer>(relaxed = true)
        every { player.isPreparingPlayback } answers { controller.isPreparingNarration(player) }
        val entered = CompletableDeferred<Unit>()
        val releaseChapter = CompletableDeferred<Long?>()
        coEvery { player.prepareChapterDuration(Url(secondChapter)!!, any(), any(), any()) } coAnswers {
            entered.complete(Unit)
            releaseChapter.await()
        }
        val reader = AndroidAudioController(mockk(relaxed = true), player, controller, InitialAudioPosition(null, firstChapter))
        try {
            runCurrent()
            reader.onBookLocationChanged(locator(secondChapter), null, false)
            runCurrent()
            assertTrue(entered.isCompleted, "the reader must be waiting for its current chapter")

            reader.togglePlayback()
            runCurrent()
            val stopped = assertNotNull(controller.currentStartTicket(player))
            verify(exactly = 0) { player.play(Url(secondChapter), null, null, null, any()) }
            mediaSessionStopRequester({ false }, controller)()
            reader.togglePlayback()
            runCurrent()

            val replacement = assertNotNull(controller.currentStartTicket(player), "the old wait discarded the retry")
            assertFalse(controller.mayStart(stopped))
            releaseChapter.complete(null)
            runCurrent()
            verify(exactly = 1) { player.play(Url(secondChapter), null, null, null, replacement) }
        } finally {
            reader.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `Home Play keeps narration preparing and takes over the pending Listen`() = runTest {
        withPreparingChapter {
            val ticket = assertNotNull(controller.currentStartTicket(player))
            home.togglePlayPause()

            assertTrue(controller.mayStart(ticket), "Home Play discarded the pending start")
            assertEquals(null, home.playbackOwner)
            complete()
            runCurrent()
            assertTrue(raw.playWhenReady)
        }
    }

    @Test
    fun `reader Play takes over the pending Listen without starting its chapter again`() = runTest {
        withPreparingChapter {
            val ticket = assertNotNull(controller.currentStartTicket(player))
            assertEquals(7L, home.playbackOwner)

            reader.togglePlayback()
            home.revokePlayback(7L)
            reader.startingFor(7L) { reader.togglePlayback() }
            runCurrent()

            assertEquals(null, home.playbackOwner)
            assertTrue(controller.mayStart(ticket), "revoking Listen discarded the user's pending Play")
            assertEquals(1, requests, "Play must reuse the same chapter load")
            assertFalse(raw.playWhenReady, "the old queue must not start during preparation")
            complete()
            runCurrent()
            verify(exactly = 1) { raw.prepare() }
            assertTrue(raw.playWhenReady)
        }
    }

    @Test
    fun `another Play for the same Listen keeps its pending start cancellable`() = runTest {
        withPreparingChapter {
            val ticket = assertNotNull(controller.currentStartTicket(player))
            reader.startingFor(7L) { reader.togglePlayback() }

            assertEquals(7L, home.playbackOwner)
            assertTrue(controller.mayStart(ticket))
            home.revokePlayback(7L)
            complete()
            runCurrent()

            assertFalse(controller.mayStart(ticket))
            verify(exactly = 0) { raw.prepare() }
            assertFalse(raw.playWhenReady)
        }
    }

    @Test
    fun `Stop can cancel a Listen start after the reader takes it over`() = runTest {
        withPreparingChapter {
            reader.togglePlayback()
            reader.stopAudio()
            complete()
            runCurrent()

            assertEquals(null, home.playbackOwner)
            assertEquals(null, controller.currentStartTicket(player))
            verify(exactly = 0) { raw.prepare() }
            assertFalse(raw.playWhenReady)
        }
    }

    @Test
    fun `Home Pause lets the new chapter become ready without starting it`() = runTest {
        withPreparingChapter {
            home.pause()
            complete()
            runCurrent()

            verify(exactly = 1) { raw.prepare() }
            assertFalse(raw.playWhenReady, "narration started after Home Pause")
        }
    }

    @Test
    fun `media session Pause after Play while the chapter loads leaves narration paused`() = runTest {
        withPreparingChapter {
            remote.play()
            remote.pause()
            complete()
            runCurrent()

            verify(exactly = 1) { raw.prepare() }
            assertFalse(raw.playWhenReady, "narration started after media-session Pause")
            assertEquals(null, home.playbackOwner)
        }
    }

    @Test
    fun `Play prepares the same narration again after media session Stop retains its idle queue`() = runTest {
        restartStoppedChapter(clearQueue = false)
    }

    @Test
    fun `Play rebuilds the same narration after Home Stop clears its queue`() = runTest {
        restartStoppedChapter(clearQueue = true)
    }

    private suspend fun TestScope.restartStoppedChapter(clearQueue: Boolean) = withPreparingChapter(realPlayer = true) {
        complete()
        runCurrent()
        assertEquals(1, raw.mediaItemCount)
        assertTrue(raw.playbackState != Player.STATE_IDLE, "the original chapter must be prepared")

        if (clearQueue) home.stop() else remote.stop()
        assertEquals(Player.STATE_IDLE, raw.playbackState)
        assertEquals(if (clearQueue) 0 else 1, raw.mediaItemCount)
        reader.togglePlayback()
        runCurrent()

        assertEquals(1, raw.mediaItemCount, "Play must load the chapter again if the queue was cleared")
        assertTrue(raw.playbackState != Player.STATE_IDLE, "Play must prepare the stopped queue again")
        assertTrue(raw.playWhenReady)
    }

    @Test
    fun `media session Play after Stop can skip the retained narration chapter`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            remote.stop()
            assertEquals(Player.STATE_IDLE, raw.playbackState)
            assertEquals(1, raw.mediaItemCount)

            // Media3's default Play button prepares an idle, nonempty timeline before playing.
            remote.prepare()
            remote.play()
            assertTrue(raw.playbackState != Player.STATE_IDLE)
            assertTrue(raw.playWhenReady)
            adjacentChapter { secondChapter }

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)

            assertEquals("neighbor.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertTrue(raw.playWhenReady)
            assertEquals(null, controller.playbackOwner)
        }
    }

    @Test
    fun `media session Play cannot give a newer generic start to the stopped narration`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            remote.stop()
            controller.takePlayback(null)
            remote.prepare()
            remote.play()
            adjacentChapter { secondChapter }

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)

            assertEquals("audio.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertEquals(null, controller.currentStartTicket(player))
        }
    }

    @Test
    fun `reopening during active narration can advance after a pending selection was cancelled by close`() = runTest {
        withPreparingChapter {
            complete()
            runCurrent()
            // The service keeps playing the old chapter while the selected chapter's clips load.
            every { raw.isPlaying } returns true
            every { raw.mediaItemCount } returns 1
            val pendingClips = CompletableDeferred<Unit>()
            adjacentChapter(pendingClips) { secondChapter }
            coEvery { smil.findChapterWithAudio(secondChapter) } returns secondChapter

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            assertTrue(controller.isPreparingNarration(player))
            coVerify(exactly = 1) { smil.getClipsForChapter(secondChapter) }
            reader.close()
            runCurrent()
            pendingClips.complete(Unit)
            runCurrent()

            val reopenedPlayer = newPlayer()
            val reopenedReader = AndroidAudioController(publication, reopenedPlayer, controller, InitialAudioPosition(null, firstChapter))
            try {
                runCurrent()
                assertEquals(raw, controller.narrationPlayer(reopenedPlayer), "same book reconnects to the existing player")
                reopenedReader.continueToChapter(secondChapter)
                runCurrent()

                coVerify(exactly = 2) { smil.getClipsForChapter(secondChapter) }
                assertEquals(7L, controller.playbackOwner)
                assertTrue(raw.playWhenReady)
            } finally {
                reopenedReader.close()
            }
        }
    }

    @Test
    fun `media session Next starts the chosen narration chapter while paused`() = runTest {
        startChapterFromMediaSession(Player.COMMAND_SEEK_TO_NEXT)
    }

    @Test
    fun `media session Previous starts the chosen narration chapter while paused`() = runTest {
        startChapterFromMediaSession(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    }

    private suspend fun TestScope.startChapterFromMediaSession(command: Int) = withPreparingChapter(realPlayer = true) {
        complete()
        runCurrent()
        home.pause()
        assertFalse(raw.playWhenReady)
        adjacentChapter { secondChapter }

        requestMediaSessionChapter(command)

        assertEquals("neighbor.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
        assertTrue(raw.playWhenReady, "the explicitly selected chapter must play")
        assertEquals(7L, home.playbackOwner)
    }

    @Test
    fun `media session Next with no chapter keeps the current narration ticket`() = runTest {
        withPreparingChapter {
            complete()
            runCurrent()
            val ticket = assertNotNull(controller.currentStartTicket(player))

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)

            assertEquals(ticket, controller.currentStartTicket(player))
        }
    }

    @Test
    fun `Pause during a media session chapter lookup keeps the selected chapter paused`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            home.pause()
            val target = CompletableDeferred<String?>()
            adjacentChapter { target.await() }

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            home.pause()
            target.complete(secondChapter)
            runCurrent()

            assertEquals("neighbor.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertFalse(raw.playWhenReady)
        }
    }

    @Test
    fun `reader Pause stops the playing chapter while media session Next prepares another`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            servicePlaying.value = true
            runCurrent()
            assertTrue(controller.isPlaying.value)
            assertTrue(raw.playWhenReady)

            val loading = CompletableDeferred<Unit>()
            adjacentChapter(loading) { secondChapter }
            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            assertTrue(controller.isPreparingNarration(player))
            assertEquals("audio.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())

            reader.togglePlayback()

            assertFalse(raw.playWhenReady, "Pause must stop the current chapter immediately")
            loading.complete(Unit)
            runCurrent()

            assertEquals("neighbor.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertFalse(raw.playWhenReady, "the selected chapter must remember the later Pause")
        }
    }

    @Test
    fun `reader Play after Pause starts the selected chapter only when preparation finishes`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            servicePlaying.value = true
            runCurrent()

            val loading = CompletableDeferred<Unit>()
            adjacentChapter(loading) { secondChapter }
            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            assertTrue(controller.isPreparingNarration(player))
            assertTrue(raw.playWhenReady)

            reader.togglePlayback()
            assertFalse(raw.playWhenReady, "Pause must stop the old chapter")
            servicePlaying.value = false
            runCurrent()
            reader.togglePlayback()
            runCurrent()

            assertEquals("audio.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertFalse(raw.playWhenReady, "Play must not restart the old chapter")
            loading.complete(Unit)
            runCurrent()

            assertEquals("neighbor.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertTrue(raw.playWhenReady, "the selected chapter must remember the later Play")
        }
    }

    @Test
    fun `a queued media session Next does not override a later Pause`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            val firstTarget = CompletableDeferred<String?>()
            adjacentChapter { firstTarget.await() }
            followingChapter()

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            home.pause()
            firstTarget.complete(secondChapter)
            runCurrent()

            assertEquals("following.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertFalse(raw.playWhenReady, "a Next accepted before Pause must not resume playback")
            assertEquals(7L, home.playbackOwner)
        }
    }

    @Test
    fun `Previous waits for the preceding media session Next before choosing a chapter`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            val loading = CompletableDeferred<Unit>()
            adjacentChapter(loading) { secondChapter }
            previousReturnsToFirstChapter()

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_NEXT)
            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_PREVIOUS)
            loading.complete(Unit)
            runCurrent()

            assertEquals("audio.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertTrue(raw.playWhenReady)
            assertEquals(7L, home.playbackOwner)
        }
    }

    @Test
    fun `Stop during media session chapter preparation prevents that selection from playing`() = runTest {
        withPreparingChapter(realPlayer = true) {
            complete()
            runCurrent()
            home.pause()
            val loading = CompletableDeferred<Unit>()
            adjacentChapter(loading) { secondChapter }

            requestMediaSessionChapter(Player.COMMAND_SEEK_TO_PREVIOUS)
            remote.stop()
            loading.complete(Unit)
            runCurrent()

            assertEquals("audio.mp3", raw.currentMediaItem?.localConfiguration?.uri?.toString())
            assertEquals(Player.STATE_IDLE, raw.playbackState)
            assertFalse(raw.playWhenReady)
        }
    }

    private fun TestScope.requestMediaSessionChapter(command: Int) {
        KoinPlatform.startKoin(emptyList(), Level.NONE)
        KoinPlatform.getKoin().declare(controller)
        try {
            val service = Robolectric.buildService(MediaPlaybackService::class.java).get()
            val callback = service.LibraryCallback(mockk())
            assertEquals(
                SessionResult.RESULT_ERROR_NOT_SUPPORTED,
                callback.onPlayerCommandRequest(mockk(), mockk(), command),
                "the session intercepts the raw track skip and routes it to narration",
            )
            runCurrent()
        } finally {
            stopKoin()
        }
    }

    private inner class PreparingChapter(realPlayer: Boolean) {
        val raw: ExoPlayer = if (realPlayer) ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build() else mockk(relaxed = true)
        val home = AndroidNowPlayingProvider(controller, ReadAloudPlayback { })
        val servicePlaying = MutableStateFlow(false)
        private val deferredClips = CompletableDeferred<List<SmilClip>>()
        var deferClips = false
        var requests = 0
            private set
        val smil = mockk<SmilLoadingManager>(relaxed = true).also {
            coEvery { it.findChapterWithAudio(firstChapter) } returns firstChapter
            coEvery { it.findNextChapterWithAudio(firstChapter) } returns null
            coEvery { it.getClipsForChapter(firstChapter) } coAnswers {
                if (deferClips) {
                    requests++
                    deferredClips.await()
                } else {
                    emptyList()
                }
            }
        }
        val publication = mockk<EpubPublication>(relaxed = true).also { book ->
            val native = mockk<Publication>(relaxed = true)
            every { native.readingOrder } returns emptyList()
            every { native.tableOfContents } returns emptyList()
            every { native.baseUrl } returns null
            every { book.publication } returns native
            coEvery { book.cover() } returns null
        }
        fun newPlayer() = MediaOverlayPlayer(
            publication,
            mockk(relaxed = true),
            smil,
            mockk<NotificationPermissionHandler>(relaxed = true).also {
                every { it.denialState } returns MutableStateFlow(PermissionDenialState.None)
            },
            controller,
            mockk<MediaSessionManager>(relaxed = true).also {
                every { it.buildCurrentMetadata() } returns MediaMetadata.EMPTY
            },
            mockk<ForegroundServiceController>(relaxed = true).also {
                every { it.startService() } returns true
            },
        )
        val player = newPlayer()
        val reader = AndroidAudioController(publication, player, controller, InitialAudioPosition(null, firstChapter))
        val remote = TtsSessionPlayer(
            if (realPlayer) raw else object : SimpleBasePlayer(Looper.getMainLooper()) {
                override fun getState(): State = State.Builder()
                    .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                    .build()

                override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> =
                    Futures.immediateVoidFuture()

                override fun handleStop(): ListenableFuture<*> = Futures.immediateVoidFuture()
            }, { null }, {}, mediaSessionStopRequester({ false }, controller),
            playWhenReadyRequester = { controller.onMediaSessionPlayWhenReady(raw, it) },
        )

        init {
            if (!realPlayer) {
                var playWhenReady = false
                every { raw.playWhenReady } answers { playWhenReady }
                every { raw.playWhenReady = any() } answers { playWhenReady = firstArg() }
            }
            bindService(raw, servicePlaying)
        }

        fun complete() {
            deferredClips.complete(listOf(SmilClip("chapter-1.xhtml#sentence", "audio.mp3", 0.0, 20.0)))
        }

        fun adjacentChapter(loading: CompletableDeferred<Unit>? = null, target: suspend () -> String?) {
            coEvery { smil.findNextChapterWithAudio(firstChapter) } coAnswers { target() }
            coEvery { smil.findPreviousChapterWithAudio(firstChapter) } coAnswers { target() }
            coEvery { smil.getClipsForChapter(secondChapter) } coAnswers {
                loading?.await()
                listOf(SmilClip("$secondChapter#sentence", "neighbor.mp3", 0.0, 20.0))
            }
        }

        fun followingChapter() {
            val thirdChapter = "chapter-3.xhtml"
            coEvery { smil.findNextChapterWithAudio(secondChapter) } returns thirdChapter
            coEvery { smil.getClipsForChapter(thirdChapter) } returns
                listOf(SmilClip("$thirdChapter#sentence", "following.mp3", 0.0, 20.0))
        }

        fun previousReturnsToFirstChapter() {
            coEvery { smil.findPreviousChapterWithAudio(firstChapter) } returns null
            coEvery { smil.findPreviousChapterWithAudio(secondChapter) } returns firstChapter
        }
    }

    private suspend fun TestScope.withPreparingChapter(
        realPlayer: Boolean = false,
        test: suspend PreparingChapter.() -> Unit,
    ) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = PreparingChapter(realPlayer)
        try {
            runCurrent()
            fixture.deferClips = true
            fixture.reader.startingFor(7L) { fixture.reader.togglePlayback() }
            runCurrent()
            assertEquals(1, fixture.requests, "the first Play must be suspended loading chapter audio")
            fixture.test()
        } finally {
            fixture.reader.close()
            controller.onServiceDestroyed()
            runCurrent()
            if (realPlayer) fixture.raw.release()
            Dispatchers.resetMain()
        }
    }

    private fun bindService(
        player: ExoPlayer,
        isPlaying: MutableStateFlow<Boolean> = MutableStateFlow(false),
        chapterAudioCompleted: Flow<Unit> = emptyFlow(),
    ) {
        val service = mockk<MediaPlaybackService>(relaxed = true)
        every { service.isPlaying } returns isPlaying
        every { service.playbackState } returns MutableStateFlow(PlaybackState.STOPPED)
        every { service.totalDuration } returns MutableStateFlow(null)
        every { service.isPlayerReady } returns MutableStateFlow(false)
        every { service.currentPosition } returns MutableStateFlow(0L)
        every { service.normalizedPosition } returns MutableStateFlow(0L)
        every { service.currentLocator } returns MutableStateFlow(null)
        every { service.chapterAudioCompleted } returns chapterAudioCompleted
        controller.onServiceCreated(service, player, mockk<MediaLibrarySession>(relaxed = true))
    }

    private fun locator(href: String) = LocatorState(href, "application/xhtml+xml", null, null, null, null, null)
}
