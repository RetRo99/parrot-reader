package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.reader.ListenTrouble
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round 4 of owner-decisions-1: the one owner of Home's Listen, with the resume check inside it (item 1), the user-only
 * cancel (item 2) and the signals that come late (item 3). Time is virtual.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenCoordinatorTest {
    /** Home's Listen of an ebook: the device voice reads it, and the engine keeps who asked for its voice (round 7). */
    private fun reader(book: String) =
        HomeDestination.Reader(serverId = "s", bookUuid = book, bookType = BookType.EBOOK, listenMode = true, listenWithDeviceVoice = true)

    private fun narration(book: String) =
        HomeDestination.Reader(serverId = "s", bookUuid = book, bookType = BookType.READALOUD, listenMode = true)

    private class Rig(scope: TestScope) {
        val nowPlaying = MutableStateFlow<String?>(null)
        var stops = 0
        /** The engine as the real one behaves: one voice, an owner kept by restarts, a revoked owner refused. */
        var owner: Long? = null
        var playing = false
        private val revoked = mutableSetOf<Long>()

        /** A fresh start: the Listen's own voice (owner = the request id) or a Play of the user (null). False when refused. */
        fun startVoice(owner: Long? = null): Boolean {
            if (owner != null && owner in revoked) return false
            this.owner = owner
            playing = true
            return true
        }
        val visibleReaders = mutableListOf<HomeDestination.Reader>()
        val ends = mutableListOf<Pair<Long, ListenEnd>>()
        val coordinator = ListenCoordinator(
            scope = scope.backgroundScope,
            nowPlayingBook = nowPlaying,
            playbackOwner = { owner },
            revokePlayback = { id ->
                revoked += id
                if (owner == id) { owner = null; if (playing) { playing = false; stops++ } }
            },
            showVisibleReader = { visibleReaders += it },
            ended = { request, end -> ends += request.id to end },
        )
        val phase get() = coordinator.requests.current.value?.phase
    }

    @Test
    fun `a Listen whose resume check still runs is already a request that Back can cancel`() = runTest {
        val rig = Rig(this)
        var finished = false
        rig.coordinator.listen(reader("b1"), needsDownload = { delay(5_000); finished = true; false })
        advanceTimeBy(1_000)
        assertEquals(ListenPhase.Checking, rig.phase)
        assertTrue(rig.coordinator.requests.current.value!!.isLoading)
        assertFalse(rig.coordinator.requests.current.value!!.hasReader)
        assertEquals(ListenPhase.Cancelled, rig.coordinator.cancel()?.let { rig.phase })
        advanceTimeBy(20_000)
        assertFalse(finished)
        assertEquals(ListenPhase.Cancelled, rig.phase)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `another book opened during the resume check cancels the Listen and its check`() = runTest {
        val rig = Rig(this)
        var finished = false
        rig.coordinator.listen(reader("b1"), needsDownload = { delay(5_000); finished = true; false })
        val first = rig.coordinator.requests.current.value!!.id // ids are never reused in a process (round 8), so no literal
        advanceTimeBy(1_000)
        rig.coordinator.listen(reader("b2"))
        advanceTimeBy(6_000)
        assertFalse(finished)
        assertEquals("b2", rig.coordinator.requests.current.value!!.destination.bookUuid)
        assertEquals(listOf(first to ListenEnd.Displaced), rig.ends)
    }

    @Test
    fun `the mini-player showing the book first does not stop the Listen claiming its playback`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"))
        advanceTimeBy(100)
        val id = rig.coordinator.requests.current.value!!.id
        rig.startVoice(id)
        rig.coordinator.started(id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(50)
        // The coordinator saw the mini-player first; the app's own now-playing observer asks next and must still get the claim.
        assertTrue(rig.coordinator.claimPlayback("b1"))
        // Round 7: the voice is the Listen's whenever it asks (it restarts on a speed change), so the claim is not used up.
        assertTrue(rig.coordinator.claimPlayback("b1"))
    }

    @Test
    fun `a passed resume check turns the Listen into a loading request with a hidden reader`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"), needsDownload = { delay(2_000); false })
        advanceTimeBy(1_999)
        assertEquals(ListenPhase.Checking, rig.phase)
        advanceTimeBy(2)
        assertEquals(ListenPhase.Loading, rig.phase)
        assertTrue(rig.coordinator.requests.current.value!!.hasReader)
    }

    @Test
    fun `a book that must be downloaded first ends the Listen and sends the user to the book`() = runTest {
        val rig = Rig(this)
        var downloads = 0
        rig.coordinator.listen(reader("b1"), needsDownload = { true }, onDownloadFirst = { downloads++ })
        advanceTimeBy(100)
        assertEquals(1, downloads)
        assertEquals(ListenPhase.Done, rig.phase)
        assertEquals(listOf(rig.coordinator.requests.current.value!!.id to ListenEnd.DownloadFirst), rig.ends)
    }

    @Test
    fun `a voice that is on and shown ends the request and a failure signal after that opens no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        advanceTimeBy(5_000)
        assertEquals(ListenPhase.Done, rig.phase)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a failure signal inside the grace after the mini-player showed the book opens no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertEquals(ListenPhase.Started, rig.phase)
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        assertTrue(rig.visibleReaders.isEmpty())
        advanceTimeBy(1_000)
        assertEquals(ListenPhase.Done, rig.phase)
    }

    @Test
    fun `a start that fails before the mini-player showed the book still opens the visible reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(50)
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        assertEquals(listOf(request.destination), rig.visibleReaders)
    }

    @Test
    fun `a started voice that never reaches the mini-player ends quietly instead of opening a reader late`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        assertEquals(ListenPhase.Done, rig.phase)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a second Listen on another book stops the first book's voice once and loads the second`() = runTest {
        val rig = Rig(this)
        val first = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(first.id)
        rig.coordinator.started(first.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        val second = rig.coordinator.listen(reader("b2"))!!
        assertEquals(1, rig.stops)
        assertEquals(ListenPhase.Loading, rig.phase)
        assertEquals("b2", rig.coordinator.requests.current.value!!.destination.bookUuid)
        // the first one's late signals change nothing
        rig.coordinator.trouble(first.id, ListenTrouble.Failed)
        advanceTimeBy(30_000)
        assertTrue(rig.visibleReaders.none { it.bookUuid == "b1" })
        assertEquals(second.id, rig.coordinator.requests.current.value!!.id)
    }

    @Test
    fun `a second Listen over a request that is only loading stops no playback`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"))
        rig.coordinator.listen(reader("b2"))
        assertEquals(0, rig.stops)
    }

    @Test
    fun `the last resort opens the visible reader when no start signal came`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        advanceTimeBy(LISTEN_LAST_RESORT_MS - 1)
        assertTrue(rig.visibleReaders.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf(request.destination), rig.visibleReaders)
        assertNull(rig.coordinator.cancel())
    }

    @Test
    fun `the last resort starts counting only after the resume check passed`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"), needsDownload = { delay(5_000); false })
        advanceTimeBy(5_000 + LISTEN_LAST_RESORT_MS - 100)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `only a user's navigation cancels a Listen`() {
        val user = HomeNavigationEvent.SwitchTab(sourceTab = HomeTab.entries.first(), tab = HomeTab.entries.last(), correlationId = "c")
        assertTrue(user.cancelsListen)
        assertTrue(HomeNavigationEvent.GoBack().cancelsListen)
        assertTrue(HomeNavigationEvent.NavigateTo(HomeDestination.SyncAndBackup).cancelsListen)
        assertFalse(HomeNavigationEvent.NavigateTo(HomeDestination.SyncAndBackup, userInitiated = false).cancelsListen)
        assertFalse(HomeNavigationEvent.NavigateToReaderReplacing("s", "b", BookType.EBOOK).cancelsListen)
        assertFalse(HomeNavigationEvent.NavigateToReaderReplacing("s", "b", BookType.EBOOK, isDeepLink = true).cancelsListen)
    }

    // Round 5, item 2: a finished request never opens the reader from a late playback signal.
    @Test
    fun `a voice started but not shown in 8 seconds ends Done and a later mini-player of that book opens no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(request.id)
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        assertEquals(ListenPhase.Done, rig.phase)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertTrue(rig.visibleReaders.isEmpty())
    }

    // QA-BUG-2501: a cold voice (model warm-up) needs far longer than 8 s to sound; ending the request then removed the hidden reader and cancelled the start.
    @Test
    fun `a slow cold voice start is not cut off at 20 seconds and the mini-player later ends the request Done`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(20_000)
        assertTrue(rig.coordinator.requests.current.value!!.hasReader)
        assertEquals(ListenPhase.Started, rig.phase)
        rig.startVoice(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(LISTEN_GRACE_MS + 100)
        assertEquals(ListenPhase.Done, rig.phase)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a late playback signal long after the Listen ended is nobody's claim`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(30 * 60_000L)
        assertFalse(rig.coordinator.claimPlayback("b1"))
    }

    @Test
    fun `a playback signal after the visible reader opened for a failed start opens no second reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        assertEquals(ListenPhase.Failed, rig.phase)
        // Round 6, item 1: the one visible reader is open already (the app keeps it when the playback shows), and the coordinator
        // claims nothing for a hidden reader that never had a voice: the playback is the visible reader's or the user's own.
        rig.startVoice()
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(listOf(request.destination), rig.visibleReaders)
    }

    // Round 5, item 3: once the playback is seen, trouble never opens the reader, whatever phase the request is in.
    @Test
    fun `trouble after the playback was claimed while the request still loaded opens no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(request.id)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        advanceTimeBy(LISTEN_LAST_RESORT_MS + 1_000)
        assertTrue(rig.visibleReaders.isEmpty())
        assertTrue(rig.ends.none { it.second == ListenEnd.Failed })
    }

    // Round 5, item 4: a cancel always stops the voice, and no reader opens after it.
    @Test
    fun `a start that lands after a cancel is refused and opens no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.cancel()
        assertFalse(rig.startVoice(request.id), "the engine refuses a start the cancelled Listen still makes")
        rig.coordinator.started(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertFalse(rig.playing)
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        advanceTimeBy(LISTEN_LAST_RESORT_MS + 1_000)
        assertTrue(rig.visibleReaders.isEmpty())
        assertEquals(ListenPhase.Cancelled, rig.phase)
    }

    @Test
    fun `a voice the hidden reader got going just before the cancel is stopped by it`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(request.id)
        rig.coordinator.cancel()
        assertEquals(1, rig.stops)
        rig.coordinator.started(request.id)
        assertEquals(1, rig.stops)
        assertFalse(rig.playing)
    }

    @Test
    fun `a cancel before any start signal stops nothing and leaves a later playback of the book alone`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"))
        rig.coordinator.cancel()
        advanceTimeBy(LISTEN_LAST_RESORT_MS + 1_000)
        assertEquals(0, rig.stops)
        assertFalse(rig.coordinator.claimPlayback("b1"))
    }

    // Round 6, item 1: every claim and every stop is keyed on the playback the hidden reader itself started (its owner), never on
    // the book and a time window, so a Play the user starts on purpose is left alone.
    @Test
    fun `a user Play of the same book 1 second after a cancelled Listen keeps playing and opens no reader`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"))
        rig.coordinator.cancel()
        advanceTimeBy(1_000)
        rig.startVoice() // the user's own Play
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(0, rig.stops)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a user Play of the same book 1 second after a Listen that failed is not the Listen's playback`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        advanceTimeBy(1_000)
        rig.startVoice()
        rig.nowPlaying.value = "b1"
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(0, rig.stops)
    }

    @Test
    fun `failed Listen stops its own voice and leaves a later same-book Play alone`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(request.id)
        rig.coordinator.started(request.id)
        rig.coordinator.trouble(request.id, ListenTrouble.Failed)
        assertEquals(1, rig.stops)
        assertFalse(rig.playing)

        advanceTimeBy(1_000)
        rig.startVoice()
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(1, rig.stops)
        assertTrue(rig.playing)
    }

    @Test
    fun `a user Play of the same book 1 second after a Listen that ended Done is not the Listen's playback`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(request.id)
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        assertEquals(ListenPhase.Done, rig.phase)
        rig.startVoice() // the user presses Play for the same book
        rig.nowPlaying.value = "b1"
        advanceTimeBy(1_000)
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(0, rig.stops)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a stale start signal of the cancelled hidden session stops nothing the user started`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.cancel()
        rig.startVoice() // the user's Play, 1 s later
        rig.nowPlaying.value = "b1"
        advanceTimeBy(1_000)
        rig.coordinator.started(request.id)
        assertEquals(0, rig.stops)
        assertTrue(rig.playing)
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a second Listen stops nothing when the first one's voice was already replaced by a Play of the user`() = runTest {
        val rig = Rig(this)
        val first = rig.coordinator.listen(reader("b1"))!!
        rig.startVoice(first.id)
        rig.coordinator.started(first.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        rig.startVoice() // the user's own Play replaced it
        rig.coordinator.listen(reader("b2"))
        assertEquals(0, rig.stops)
    }

    // Round 6, found on the Fold 3 and the emulator (the first fix of item 1 broke every normal Listen): the hidden reader's start signal
    // can land before the engine counted the voice it is about to start (the "start pending" flag comes first), so what is read in
    // the signal is the one before. That voice is still the Listen's own.
    @Test
    fun `a start signal read before the engine counted the voice still claims that voice and opens no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id) // the engine has not taken the voice yet
        rig.startVoice(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(50)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertEquals(0, rig.stops)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a Play of the user after a Listen whose start signal was read early is still left alone`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        rig.startVoice(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(50)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        advanceTimeBy(LISTEN_GRACE_MS + 100)
        assertEquals(ListenPhase.Done, rig.phase)
        rig.startVoice() // the user's own Play, 1 s after
        rig.nowPlaying.value = null
        rig.nowPlaying.value = "b1"
        advanceTimeBy(1_000)
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(0, rig.stops)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a stale start read early after a cancel is refused and leaves the Play of the user alone`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.cancel()
        rig.coordinator.started(request.id) // read before the engine took the voice
        assertFalse(rig.startVoice(request.id))
        rig.startVoice() // the user's Play afterwards
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertEquals(0, rig.stops)
        assertTrue(rig.playing)
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `manual narration Play for the same book after a slow Listen belongs to the user`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        assertEquals(ListenPhase.Done, rig.phase)

        rig.startVoice()
        assertFalse(rig.coordinator.claimPlayback("b1"), "an unowned manual Play must not be claimed by the finished Listen")
    }

    @Test
    fun `a delayed mini-player still claims the exact narration owner and its restarts`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        rig.startVoice(request.id)
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 65_000)
        assertEquals(ListenPhase.Done, rig.phase)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a Listen that failed or was cancelled has no late claim`() = runTest {
        val rig = Rig(this)
        val failed = rig.coordinator.listen(narration("b1"))!!
        rig.coordinator.trouble(failed.id, ListenTrouble.Failed)
        advanceTimeBy(1_000)
        assertFalse(rig.coordinator.claimPlayback("b1", owner = failed.id))
        val cancelled = rig.coordinator.listen(narration("b2"))!!
        rig.coordinator.cancel()
        advanceTimeBy(1_000)
        assertFalse(rig.coordinator.claimPlayback("b2", owner = cancelled.id), "cancelled ${cancelled.id}")
    }

    @Test
    fun `the late claim of a narration voice is never another book's`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        assertFalse(rig.coordinator.claimPlayback("b2"))
    }

    @Test
    fun `an ebook device voice has no late claim and its owner decides`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        rig.startVoice() // the user's own Play, no owner
        assertFalse(rig.coordinator.claimPlayback("b1"))
    }
}
