package com.retro99.reader.ui.audiobook

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.queue.AudiobookQueue
import com.retro99.reader.domain.queue.FixedQueueProfile
import com.retro99.reader.domain.queue.QueuedAudiobook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AudiobookQueueRunnerTest {
    private val ended = LoadedAudiobook("s", "ended")
    private val a = QueuedAudiobook("s", "a")
    private val b = QueuedAudiobook("s", "b")
    private val log = mutableListOf<String>()
    private val queue = AudiobookQueue(InMemoryPreferences(), FixedQueueProfile())

    private inner class Player : AudiobookTrackPlayer {
        var playing = false
        override val isPlaying get() = playing
        override val isBuffering = false
        override val currentTrackIndex = 0
        override val currentPositionMs = 0L
        override val currentTrackDurationMs = 0L
        override val trackCount = 1
        override val speed = 1f
        override fun trackDurationsMs(): List<Long?> = emptyList()
        override fun setTracks(files: List<String>) = Unit
        override fun prepare() = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekTo(trackIndex: Int, positionMs: Long) = Unit
        override fun setSpeed(speed: Float) = Unit
        override fun setListener(listener: AudiobookTrackPlayer.Listener?) { log += "listener=${listener}" }
    }

    private inner class Host : AudiobookPlaybackHost {
        var onEnded: ((LoadedAudiobook) -> Unit)? = null
        val player = Player()
        override var currentBook: LoadedAudiobook? = ended
        override fun playerFor(bookUuid: String): AudiobookTrackPlayer? = null
        override fun currentPlayer(): AudiobookTrackPlayer = player
        override fun isPlayingBook(bookUuid: String) = false
        override fun listTrackFiles(directory: String): List<String>? = null
        override suspend fun ensurePermission() = true
        override suspend fun start(): Result<AudiobookTrackPlayer> = Result.success(player)
        override fun setCurrentBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) = Unit
        override fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) = Unit
        override fun release() = Unit
        override fun setOnBookEnded(callback: ((LoadedAudiobook) -> Unit)?) { onEnded = callback }
    }

    private val host = Host()
    private val failing = mutableSetOf<QueuedAudiobook>()
    private var sleepEnded = false

    private val runner = AudiobookQueueRunner(
        queue = queue,
        host = host,
        starter = { book, takeOver ->
            log += "start ${book.bookUuid}"
            if (book in failing) StartResult.Unavailable else { takeOver(); log += "started ${book.bookUuid}"; StartResult.Started }
        },
        sleepTimerEndedPlayback = { sleepEnded },
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    )

    @Test
    fun `the host is told to report a book that ends`() {
        assertNotNull(host.onEnded)
    }

    @Test
    fun `a book that ends with nothing queued starts nothing`() = runTest {
        runner.onBookEnded(ended)
        assertEquals(emptyList(), log)
    }

    @Test
    fun `the first queued book starts and leaves the queue`() = runTest {
        queue.add(a); queue.add(b)
        runner.onBookEnded(ended)
        assertEquals(listOf("start a", "listener=null", "started a"), log)
        assertEquals(listOf(b), queue.entries.value)
    }

    @Test
    fun `the old screen is let go of before the player changes hands and told which book follows`() = runTest {
        queue.add(a)
        val seen = mutableListOf<QueueAdvance>()
        val collected = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).let { scope ->
            scope.launch { runner.advanced.collect { seen += it } }
        }
        runner.onBookEnded(ended)
        collected.cancel()
        assertEquals(listOf(QueueAdvance(ended, a)), seen)
        assertTrue(log.indexOf("listener=null") < log.indexOf("started a"))
    }

    @Test
    fun `nothing starts when the sleep timer just ended playback and the queue is kept`() = runTest {
        queue.add(a)
        sleepEnded = true
        runner.onBookEnded(ended)
        assertEquals(emptyList(), log)
        assertEquals(listOf(a), queue.entries.value)
    }

    @Test
    fun `a book that cannot start is dropped and the next one is tried`() = runTest {
        queue.add(a); queue.add(b)
        failing += a
        runner.onBookEnded(ended)
        assertEquals(listOf("start a", "start b", "listener=null", "started b"), log)
        assertEquals(emptyList(), queue.entries.value)
    }

    @Test
    fun `the book that just ended is not started again from the queue`() = runTest {
        queue.add(QueuedAudiobook("s", "ended")); queue.add(b)
        runner.onBookEnded(ended)
        assertEquals(listOf("start b", "listener=null", "started b"), log)
    }

    @Test
    fun `an ended book reported by the host reaches the runner`() = runTest {
        queue.add(a)
        host.onEnded!!.invoke(ended)
        assertEquals(listOf("start a", "listener=null", "started a"), log)
        assertNull(queue.entries.value.firstOrNull())
    }

    @kotlin.test.AfterTest fun forgetMobileDataAnswers() = com.retro99.base.network.MobileDataAnswers.Session.reset()

    @Test
    fun `a yes given in the queue is the same yes the book page remembers for audiobooks`() = runTest {
        val session = com.retro99.base.network.MobileDataAnswers.Session
        queue.add(a)
        val r = runnerWith { _, takeOver ->
            if (!session.isAccepted("book:AUDIOBOOK")) StartResult.NeedsMobileData else { takeOver(); StartResult.Started }
        }
        advanceFrom(r)
        assertEquals(QueueStatus(a, QueueHold.NeedsMobileData), r.status.value)
        r.allowMobileData(a); runCurrent()
        assertTrue(session.isAccepted("book:AUDIOBOOK"))
        assertEquals(emptyList(), queue.entries.value)
    }

    @Test
    fun `closing the player while the next book is got ready cancels the advance and keeps the entry`() = runTest {
        queue.add(a)
        val release = CompletableDeferred<Unit>()
        val r = runnerWith { _, takeOver -> release.await(); if (takeOver()) StartResult.Started else StartResult.Cancelled }
        val seen = mutableListOf<QueueAdvance>()
        backgroundScope.launch { r.advanced.collect { seen += it } }
        advanceFrom(r)
        host.currentBook = null
        advanceTimeBy(500); runCurrent()
        release.complete(Unit); runCurrent()
        assertEquals(listOf(a), queue.entries.value)
        assertEquals(emptyList(), seen)
        assertNull(r.status.value)
    }

    private fun TestScope.runnerWith(
        timeoutMs: Long = 600_000L,
        start: suspend (QueuedAudiobook, () -> Boolean) -> StartResult,
    ) = AudiobookQueueRunner(
        queue = queue, host = host, starter = { book, takeOver -> start(book, takeOver) },
        sleepTimerEndedPlayback = { false }, scope = backgroundScope,
        startTimeoutMs = timeoutMs, watchEveryMs = 100,
    )

    private fun TestScope.advanceFrom(r: AudiobookQueueRunner) {
        backgroundScope.launch { r.onBookEnded(ended) }
        runCurrent()
    }

    @Test
    fun `the book stays queued while it is got ready and leaves when it starts`() = runTest {
        queue.add(a); queue.add(b)
        val release = CompletableDeferred<Unit>()
        val r = runnerWith { _, takeOver -> release.await(); takeOver(); StartResult.Started }
        advanceFrom(r)
        assertEquals(listOf(a, b), queue.entries.value)
        assertEquals(QueueStatus(a, QueueHold.GettingReady), r.status.value)
        release.complete(Unit); runCurrent()
        assertEquals(listOf(b), queue.entries.value)
        assertNull(r.status.value)
    }

    @Test
    fun `starting another book while it is got ready cancels the advance and keeps the entry`() = runTest {
        queue.add(a)
        val release = CompletableDeferred<Unit>()
        val r = runnerWith { _, takeOver -> release.await(); if (takeOver()) StartResult.Started else StartResult.Cancelled }
        val seen = mutableListOf<QueueAdvance>()
        backgroundScope.launch { r.advanced.collect { seen += it } }
        advanceFrom(r)
        host.currentBook = LoadedAudiobook("s", "other")
        release.complete(Unit); runCurrent()
        assertEquals(listOf(a), queue.entries.value)
        assertEquals(emptyList(), seen)
        assertEquals(emptyList(), log.filter { it.startsWith("listener=") })
        assertNull(r.status.value)
    }

    @Test
    fun `the ended book played again by hand is not taken over`() = runTest {
        queue.add(a)
        val release = CompletableDeferred<Unit>()
        val r = runnerWith { _, takeOver -> release.await(); if (takeOver()) StartResult.Started else StartResult.Cancelled }
        advanceFrom(r)
        host.player.playing = true
        release.complete(Unit); runCurrent()
        assertEquals(listOf(a), queue.entries.value)
    }

    @Test
    fun `opening another book frees the waiting at once not at the end of the download`() = runTest {
        queue.add(a)
        val r = runnerWith { _, takeOver -> awaitCancellation() }
        advanceFrom(r)
        assertEquals(QueueStatus(a, QueueHold.GettingReady), r.status.value)
        host.currentBook = LoadedAudiobook("s", "other")
        advanceTimeBy(500); runCurrent()
        assertNull(r.status.value)
        assertEquals(listOf(a), queue.entries.value)
    }

    @Test
    fun `a book that takes too long to get ready stays queued and the person is told`() = runTest {
        queue.add(a); queue.add(b)
        val r = runnerWith(timeoutMs = 5_000) { _, _ -> awaitCancellation() }
        val notices = mutableListOf<QueueNotice>()
        backgroundScope.launch { r.notices.collect { notices += it } }
        advanceFrom(r)
        advanceTimeBy(5_001); runCurrent()
        assertEquals(listOf(a, b), queue.entries.value)
        assertEquals(QueueStatus(a, QueueHold.TimedOut), r.status.value)
        assertEquals(listOf<QueueNotice>(QueueNotice.TimedOut(a)), notices)
    }

    @Test
    fun `a download that needs mobile data waits for a yes and is not started silently`() = runTest {
        queue.add(a); queue.add(b)
        val tried = mutableListOf<String>()
        val r = runnerWith { book, _ -> tried += book.bookUuid; StartResult.NeedsMobileData }
        val notices = mutableListOf<QueueNotice>()
        backgroundScope.launch { r.notices.collect { notices += it } }
        advanceFrom(r)
        assertEquals(listOf(a, b), queue.entries.value)
        assertEquals(listOf("a"), tried)
        assertEquals(QueueStatus(a, QueueHold.NeedsMobileData), r.status.value)
        assertEquals(listOf<QueueNotice>(QueueNotice.NeedsMobileData(a)), notices)
    }

    @Test
    fun `a yes to mobile data starts the held book when nothing plays`() = runTest {
        queue.add(a); queue.add(b)
        val answers = com.retro99.base.network.MobileDataAnswers.Session
        val r = runnerWith { book, takeOver ->
            if (!answers.isAccepted("book:AUDIOBOOK")) StartResult.NeedsMobileData else { takeOver(); StartResult.Started }
        }
        advanceFrom(r)
        r.allowMobileData(a); runCurrent()
        assertEquals(listOf(b), queue.entries.value)
        assertNull(r.status.value)
        assertTrue(answers.isAccepted("book:AUDIOBOOK"))
    }

    @Test
    fun `a yes to mobile data does not start anything while a book plays`() = runTest {
        queue.add(a)
        val answers = com.retro99.base.network.MobileDataAnswers.Session
        val r = runnerWith { book, takeOver ->
            if (!answers.isAccepted("book:AUDIOBOOK")) StartResult.NeedsMobileData else { takeOver(); StartResult.Started }
        }
        advanceFrom(r)
        host.player.playing = true
        r.allowMobileData(a); runCurrent()
        assertEquals(listOf(a), queue.entries.value)
    }

    @Test
    fun `a book that cannot start is dropped with a notice and the next one is tried`() = runTest {
        queue.add(a); queue.add(b)
        val r = runnerWith { book, takeOver -> if (book == a) StartResult.Unavailable else { takeOver(); StartResult.Started } }
        val notices = mutableListOf<QueueNotice>()
        backgroundScope.launch { r.notices.collect { notices += it } }
        advanceFrom(r)
        assertEquals(emptyList(), queue.entries.value)
        assertEquals(listOf<QueueNotice>(QueueNotice.Dropped(a)), notices)
    }
}
