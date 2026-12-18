package com.retro99.reader.ui.audiobook

import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Ok
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.database.api.books.PositionEntity
import com.retro99.reader.domain.usecase.ObserveArrivedPositionUseCase
import com.retro99.reader.domain.audio.buildAudiobookPosition
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.ui.playback.AudioExtras
import com.retro99.reader.ui.reader.ReaderOpenTrace
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.usecase.SyncNowUseCase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AudiobookPlayerPlaybackTest {
    @Test fun explicitStartRestoresTheSavedPlaceBeforePlayingAndBackKeepsThePausedSession() = playbackTest {
        val player = open(startPlaying = true)
        runCurrent()
        assertEquals(listOf("prepare"), calls)

        ready()
        assertEquals(listOf("prepare", "seek:24000", "play"), calls)
        player.onIntent(AudiobookPlayerIntent.PlayPauseClicked)
        player.close()
        player.close()
        runCurrent()
        assertEquals(1, closes)
        verify(exactly = 0) { host.release() }
        assertFalse(playing)

        val reopened = open(startPlaying = false)
        runCurrent()
        assertFalse(reopened.viewState.value.isPlaying)
        assertEquals(24_000L, reopened.viewState.value.currentPositionMs)

        reopened.onIntent(AudiobookPlayerIntent.PlayPauseClicked)
        assertTrue(playing)
        assertEquals(listOf("prepare", "seek:24000", "play", "pause", "play"), calls)
    }

    @Test fun downloadedPlaybackRestoresTheSavedPlaceWhileTheOpenSyncIsStillPending() = playbackTest {
        bookOpenSync = CompletableDeferred()
        val player = open(startPlaying = false)
        runCurrent()
        assertEquals(24_000L, player.viewState.value.currentPositionMs)
        assertFalse(player.viewState.value.isPlaying)
        assertTrue(calls.isEmpty())
        assertEquals(1, bookOpenRequests)
        assertFalse(bookOpenSync.isCompleted)

        player.onIntent(AudiobookPlayerIntent.PlayPauseClicked)
        runCurrent()
        ready()
        assertEquals(listOf("prepare", "seek:24000", "play"), calls)
    }

    @Test fun aRemoteOnlyPositionArrivingWhileIdleBecomesTheFirstPlayTarget() = playbackTest {
        openPlace = null
        bookOpenSync = CompletableDeferred()
        val player = open(startPlaying = false)
        runCurrent()
        assertEquals(0L, player.viewState.value.currentPositionMs)

        receiveRemotePlace()
        runCurrent()
        assertEquals(24_000L, player.viewState.value.currentPositionMs)
        assertFalse(player.viewState.value.isPlaying)

        player.onIntent(AudiobookPlayerIntent.PlayPauseClicked)
        runCurrent()
        ready()
        assertEquals(listOf("prepare", "seek:24000", "play"), calls)
    }

    @Test fun aRemoteOnlyPositionDoesNotChangeAPlayRequestAlreadyPreparing() = playbackTest {
        openPlace = null
        bookOpenSync = CompletableDeferred()
        startService = CompletableDeferred()
        val player = open(startPlaying = false)
        runCurrent()
        player.onIntent(AudiobookPlayerIntent.PlayPauseClicked)
        runCurrent()

        receiveRemotePlace()
        runCurrent()
        assertEquals(0L, player.viewState.value.currentPositionMs)

        startService.complete(Unit)
        runCurrent()
        ready()
        assertEquals(listOf("prepare", "play"), calls)
    }

    @Test fun redundantReadyDoesNotReplayAnExplicitRequestAfterBrowserRefusal() = playbackTest {
        refuseNextPlay = true
        val player = open(startPlaying = true)
        runCurrent()
        ready()
        assertTrue(player.viewState.value.autoplayBlocked)

        ready()
        assertEquals(1, calls.count { it == "play" })
        assertFalse(playing)
        player.onIntent(AudiobookPlayerIntent.PlayPauseClicked)
        assertTrue(playing)
        assertFalse(player.viewState.value.autoplayBlocked)
    }

    @Test fun closingDuringPreparationDoesNotStartPlaybackWhenTheHostBecomesReady() = playbackTest {
        val player = open(startPlaying = true)
        runCurrent()
        assertEquals(listOf("prepare"), calls)
        player.close()
        ready()
        assertFalse(playing)
        assertEquals(listOf("prepare"), calls)
    }

    private fun playbackTest(block: Rig.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rig = Rig(this)
        try {
            rig.block()
        } finally {
            rig.viewModels.forEach { it.viewModelScope.cancel() }
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private class Rig(private val scope: TestScope) {
        val calls = mutableListOf<String>()
        val viewModels = mutableListOf<AudiobookPlayerViewModel>()
        var closes = 0
        var playing = false
        var refuseNextPlay = false
        var bookOpenRequests = 0
        var bookOpenSync = CompletableDeferred<SyncResult>(SyncResult.NotConfigured)
        var startService = CompletableDeferred(Unit)
        private val sync = SyncNowUseCase(object : SyncRepository {
            override suspend fun sync(): SyncResult = SyncResult.NotConfigured
            override suspend fun requestSync(request: SyncRequest): SyncResult {
                if (request.reason != SyncTriggerReason.BOOK_OPEN) return sync()
                bookOpenRequests++
                return bookOpenSync.await()
            }
        })
        private var listener: AudiobookTrackPlayer.Listener? = null
        private var offset = 0L
        private var loaded: LoadedAudiobook? = null
        private val saved = buildAudiobookPosition("book", LOCAL_SERVER_ID, 0, 24_000, 1, listOf(180_000L), 1)
        var openPlace: PositionDomainModel? = saved
        private val remotePlace = MutableStateFlow<PositionEntity?>(null)

        fun receiveRemotePlace() {
            remotePlace.value = mockk(relaxed = true) {
                every { bookUuid } returns "book"
                every { audioTimestampMs } returns 24_000L
                every { bookTimeMs } returns 24_000L
                every { totalDurationMs } returns 180_000L
                every { totalProgression } returns 24.0 / 180
                every { chapterIndex } returns 0
                every { sourceDeviceId } returns "remote-device"
            }
        }

        private val track = mockk<AudiobookTrackPlayer>(relaxed = true) {
            every { currentPositionMs } answers { offset }
            every { currentTrackDurationMs } returns 180_000
            every { trackCount } returns 1
            every { trackDurationsMs() } returns listOf(180_000L)
            every { isPlaying } answers { playing }
            every { speed } returns 1f
            every { setListener(any()) } answers { listener = firstArg() }
            every { prepare() } answers { calls.add("prepare") }
            every { restoreTo(any(), any()) } answers {
                offset = secondArg()
                calls += "seek:$offset"
            }
            every { play() } answers {
                calls += "play"
                if (refuseNextPlay) {
                    refuseNextPlay = false
                    listener?.onAutoplayBlocked()
                } else {
                    playing = true
                    listener?.onIsPlayingChanged(true)
                }
            }
            every { pause() } answers {
                calls += "pause"
                playing = false
                listener?.onIsPlayingChanged(false)
            }
        }
        val host = mockk<AudiobookPlaybackHost>(relaxed = true) {
            every { currentBook } answers { loaded }
            every { playerFor("book") } answers { if (loaded == null) null else track }
            every { listTrackFiles("/fixture") } returns listOf("/fixture/01.m4b")
            every { setCurrentBook(any(), any(), any(), any(), any()) } answers {
                loaded = LoadedAudiobook(firstArg(), secondArg())
            }
            coEvery { streamTracks(any(), any()) } returns null
            coEvery { start() } coAnswers {
                startService.await()
                Result.success(track)
            }
        }
        private val book = BookDomainModel.LibraryBook(
            uuid = "book", serverId = LOCAL_SERVER_ID, serverType = null, title = "QA",
            description = null, coverUrl = null, author = null, publicationDate = null,
            addedAt = "", lastOpenedAt = null, mediaResources = emptyList(),
        )

        fun runCurrent() = scope.runCurrent()

        fun ready() {
            listener?.onReady()
            runCurrent()
        }

        fun open(startPlaying: Boolean) = AudiobookPlayerViewModel(
            serverId = LOCAL_SERVER_ID,
            bookUuid = "book",
            readerOpenTrace = ReaderOpenTrace(null, null),
            onClose = { closes++ },
            startPlaying = startPlaying,
            playbackHost = host,
            downloads = mockk(relaxed = true),
            readerSettingsRepository = mockk {
                every { getReaderSettings() } returns flowOf(ReaderSettingsDomainModel())
                coEvery { prepareEbook(any(), any(), any()) } returns Ok("/fixture")
            },
            saveReadingProgressUseCase = mockk { coEvery { this@mockk(any()) } returns Ok(Unit) },
            propagateToLinkedCopiesUseCase = mockk(relaxed = true),
            syncNowUseCase = sync,
            getReadingProgressWithConflictUseCase = mockk {
                coEvery { this@mockk(any(), any()) } coAnswers { Ok(ReadingProgressResult.Resolved(openPlace)) }
                coEvery { downloaded(any(), any()) } coAnswers { Ok(ReadingProgressResult.Resolved(openPlace)) }
            },
            getBookByUuidUseCase = mockk { every { this@mockk(any(), any(), any()) } returns flowOf(Ok(book)) },
            getAudioTrackDurationsUseCase = mockk { coEvery { this@mockk(any(), any()) } returns listOf(180_000L) },
            analytics = mockk(relaxed = true),
            sleepTimer = mockk {
                every { state } returns MutableStateFlow(null)
                every { expiredBook } returns MutableSharedFlow()
                every { lastCustomMinutes } returns 15
            },
            productUsage = mockk(relaxed = true),
            resolvePositionConflictUseCase = mockk(),
            observeArrivedPositionUseCase = ObserveArrivedPositionUseCase(
                mockk {
                    every { observePositionByBookUuid("book") } returns flowOf(null)
                    every { observeRemotePositionByBookUuid("book") } returns remotePlace
                },
                { SourceDeviceIdentity("qa") },
            ),
            serverRegistry = mockk(),
            installationDeviceIdentity = { SourceDeviceIdentity("qa") },
            audiobookQueue = mockk { every { entries } returns MutableStateFlow(emptyList()) },
            queueRunner = mockk {
                every { advanced } returns MutableSharedFlow()
                every { status } returns MutableStateFlow(null)
                every { notices } returns MutableSharedFlow()
            },
            audioExtrasSettings = mockk { every { state } returns MutableStateFlow(AudioExtras()) },
            finishMarks = mockk { every { observe(any()) } returns flowOf(null) },
            chapterLoader = mockk { coEvery { load(any(), any(), any(), any(), any(), any()) } returns emptyList() },
        ).also(viewModels::add)
    }
}
