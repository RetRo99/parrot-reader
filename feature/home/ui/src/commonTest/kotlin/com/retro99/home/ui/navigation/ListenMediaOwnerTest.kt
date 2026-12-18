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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-1070: where the media player keeps an owner for narration and audiobooks (Android), the claim of a Listen's playback is told
 * by that owner like the device voice's. Android also marks the book at open before playback starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenMediaOwnerTest {
    private fun narration(book: String, type: BookType = BookType.READALOUD) =
        HomeDestination.Reader(serverId = "s", bookUuid = book, bookType = type, listenMode = true, listenWithDeviceVoice = false)

    private class Rig(scope: TestScope) {
        val nowPlaying = MutableStateFlow<String?>(null)
        /** The media player as the real one behaves: one playback, an owner set by the hidden reader's start, none for anybody else's. */
        var owner: Long? = null
        val coordinator = ListenCoordinator(
            scope = scope.backgroundScope,
            nowPlayingBook = nowPlaying,
            playbackOwner = { owner },
            revokePlayback = { id -> if (owner == id) owner = null },
            showVisibleReader = {},
            allowsUnownedMediaPreparation = true,
        )
    }

    @Test
    fun `a Play of the user within a minute after a slow Listen is not taken for the Listen's`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        rig.owner = request.id
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        assertEquals(ListenPhase.Done, rig.coordinator.requests.current.value?.phase)
        rig.owner = null // the user presses Play for the same book
        for (later in listOf(0L, 5_000L, 40_000L, 20_000L)) {
            advanceTimeBy(later)
            assertFalse(rig.coordinator.claimPlayback("b1"), "the user's Play was taken for the Listen's playback")
        }
    }

    @Test
    fun `the late mini-player of the Listen's own narration is claimed by its owner at any time`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        rig.owner = request.id
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 65_000)
        assertTrue(rig.coordinator.claimPlayback("b1"), "the Listen's own playback opened a reader")
        assertTrue(rig.coordinator.claimPlayback("b1"), "its restarts are the Listen's too")
    }

    @Test
    fun `an unowned playback after the request is Done has no claim`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1", BookType.AUDIOBOOK))!!
        rig.owner = request.id
        rig.coordinator.started(request.id)
        advanceTimeBy(LISTEN_MINI_PLAYER_WAIT_MS + 1_000)
        rig.owner = null
        assertFalse(rig.coordinator.claimPlayback("b1"))
    }

    @Test
    fun `the book showing as the reader opens is the Listen's own once and a later Play of the user is not`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        // The hidden reader marks its book at open, before any Play: no owner yet.
        assertTrue(rig.coordinator.claimPlayback("b1"))
        assertFalse(rig.coordinator.claimPlayback("b1"), "a second claim with no owner is the user's")
        rig.owner = request.id
        assertTrue(rig.coordinator.claimPlayback("b1"))
    }

    @Test
    fun `a Play of the user while the Listen is started and shown nowhere is not the Listen's`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("b1"))!!
        rig.owner = request.id
        rig.coordinator.started(request.id)
        rig.owner = null
        assertFalse(rig.coordinator.claimPlayback("b1"))
        assertNull(rig.owner)
    }

    @Test
    fun `a Listen for book A then a Play of the user for book B opens B's reader and stops nothing of B`() = runTest {
        val rig = Rig(this)
        val request = rig.coordinator.listen(narration("A"))!!
        rig.owner = request.id
        rig.owner = null // the user presses Play for B, replacing the owner
        rig.coordinator.cancel()
        assertFalse(rig.coordinator.claimPlayback("B"), "B is another book: it opens its reader")
        assertNull(rig.owner)
    }
}
