package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Round 7 of owner-decisions-1: Home's Listen knows its voice by who asked for it (the request id the hidden reader hands the engine),
 * not by counting engine starts. A start of the same session (a speed change, the next sentence, a chapter hand-over, a retry) keeps
 * the owner; a start nobody of the Listen asked for (a Play of the user, another book) clears it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenOwnerTest {
    private fun reader(book: String) =
        HomeDestination.Reader(serverId = "s", bookUuid = book, bookType = BookType.EBOOK, listenMode = true, listenWithDeviceVoice = true)

    /** The app's one engine as the real one behaves: one voice, an owner kept by restarts, a revoked owner refused. It outlives every Home view model. */
    private class Engine {
        var serial = 0L
        var owner: Long? = null
        var playing = false
        var stops = 0
        val revoked = mutableSetOf<Long>()

        /** A fresh start: the Listen's own (owner = request id) or a Play of the user (null). False when refused. */
        fun start(owner: Long?): Boolean {
            if (owner != null && owner in revoked) return false
            this.owner = owner
            serial++
            playing = true
            return true
        }

        fun revoke(id: Long) {
            revoked += id
            if (owner == id && playing) { playing = false; stops++ }
        }
    }

    /** One Home view model's coordinator on [engine] (a second Rig on the same engine is the view model made again). */
    private class Rig(scope: TestScope, val engine: Engine = Engine()) {
        val nowPlaying = MutableStateFlow<String?>(null)
        val serial get() = engine.serial
        val owner get() = engine.owner
        val playing get() = engine.playing
        val stops get() = engine.stops

        fun start(owner: Long?): Boolean = engine.start(owner)

        /** A start of the same session: a speed change, the next sentence, a hand-over, a retry. */
        fun restart() { engine.serial++ }

        val visibleReaders = mutableListOf<HomeDestination.Reader>()
        val coordinator = ListenCoordinator(
            scope = scope.backgroundScope,
            nowPlayingBook = nowPlaying,
            playbackOwner = { engine.owner },
            revokePlayback = engine::revoke,
            showVisibleReader = { visibleReaders += it },
        )
        val phase get() = coordinator.requests.current.value?.phase
    }

    @Test
    fun `a speed change and the next sentence after the Listen's voice keep it claimed and open no reader`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.start(request.id)
        rig.coordinator.started(request.id)
        rig.nowPlaying.value = "b1"
        advanceTimeBy(50)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        advanceTimeBy(LISTEN_GRACE_MS + 100)
        rig.restart() // the speed changed from the mini-player
        rig.nowPlaying.value = null
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertTrue(rig.coordinator.claimPlayback("b1"), "the restarted voice is still the Listen's")
        rig.restart() // the next sentence
        rig.nowPlaying.value = null
        rig.nowPlaying.value = "b1"
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `another Listen stops the first one's voice after the voice restarted`() = runTest {
        val rig = Rig(this)
        val first = rig.coordinator.listen(reader("b1"))!!
        rig.start(first.id)
        rig.coordinator.started(first.id)
        rig.restart()
        rig.coordinator.listen(reader("b2"))
        assertEquals(1, rig.stops)
        assertFalse(rig.playing)
    }

    @Test
    fun `a cancel stops the Listen's voice after it restarted`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.start(request.id)
        rig.restart()
        rig.coordinator.cancel()
        assertEquals(1, rig.stops)
        assertFalse(rig.playing)
    }

    @Test
    fun `a Play of the user for the same book while the Listen loads is not claimed and not stopped by a cancel`() = runTest {
        val rig = Rig(this)
        rig.coordinator.listen(reader("b1"))
        rig.start(null) // the user's own Play
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertFalse(rig.coordinator.claimPlayback("b1"))
        rig.coordinator.cancel()
        assertEquals(0, rig.stops)
        assertTrue(rig.playing)
    }

    @Test
    fun `a Play of another book between the tap and the voice is not adopted as the Listen's`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.start(null) // another book's Play
        rig.nowPlaying.value = "b2"
        assertFalse(rig.coordinator.claimPlayback("b2"))
        rig.coordinator.started(request.id) // the start signal reads the serial of that Play
        rig.start(request.id) // the Listen's own voice replaces it
        rig.nowPlaying.value = "b1"
        advanceTimeBy(100)
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a cancel then an early start signal while the book is already now-playing stops the voice`() = runTest {
        val rig = Rig(this)
        rig.nowPlaying.value = "b1" // the mini-player already shows this book (a paused session)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.cancel()
        rig.coordinator.started(request.id) // the start signal landed after the cancel, before the engine counted the voice
        rig.start(request.id) // the voice of the hidden reader, which began just before the cancel
        advanceTimeBy(100)
        assertFalse(rig.playing, "the voice keeps playing after the cancel")
        assertTrue(rig.visibleReaders.isEmpty())
    }

    @Test
    fun `a start the cancelled Listen still makes is refused`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(reader("b1"))!!
        rig.coordinator.cancel()
        assertFalse(rig.start(request.id))
        assertFalse(rig.playing)
    }

    // Round 8, item 1: the engine outlives the Home view model, so a request id must be unique in the process.
    @Test
    fun `a Listen after the view model was made again is not refused for the id of a cancelled one`() = runTest {
        val engine = Engine()
        val before = Rig(this, engine)
        before.coordinator.listen(reader("b1"))
        before.coordinator.cancel() // the engine now refuses that request's owner id
        val after = Rig(this, engine) // the activity was recreated: a new Home view model with a new coordinator
        val request = after.coordinator.listen(reader("b1"))!!
        assertTrue(after.start(request.id), "the new Listen got the id ${request.id}, which the engine refuses since the cancel before")
        assertTrue(after.playing)
    }

    @Test
    fun `two view models never give the same owner id`() = runTest {
        val first = Rig(this).coordinator.listen(reader("b1"))!!
        val second = Rig(this).coordinator.listen(reader("b2"))!!
        assertTrue(first.id != second.id, "both requests got id ${first.id}")
    }
}
