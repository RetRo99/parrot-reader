package com.retro99.reader.ui.playback

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.media.MediaOverlayPlayer
import com.retro99.reader.ui.navigator.AndroidAudioController
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * QA-BUG-1070: the media player (narration, audiobooks) keeps who asked for its playback, as the device voice's engine does, so the
 * cancel of a Home Listen stops that playback and only that, a start it still has in flight is refused, and the playback of the
 * user is never taken for the Listen's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaPlaybackOwnerTest {
    private val controller = MediaPlaybackController()
    private val provider = AndroidNowPlayingProvider(controller, ReadAloudPlayback { })

    private fun playing(book: String, type: BookType = BookType.READALOUD) =
        controller.setCurrentPlayingBook("server", book, type)

    @Test
    fun `the provider tells the media owner and says the media player keeps one`() {
        assertTrue(provider.keepsMediaOwner)
        controller.takePlayback(7L)
        assertEquals(7L, provider.playbackOwner)
        controller.takePlayback(null)
        assertNull(provider.playbackOwner)
    }

    @Test
    fun `a cancel stops a narration the hidden reader started`() {
        controller.takePlayback(7L)
        playing("b1")
        provider.revokePlayback(7L)
        assertNull(controller.nowPlayingBook.value, "the narration of the cancelled Listen still plays")
        assertNull(provider.playbackOwner)
    }

    @Test
    fun `a cancel stops an audiobook the hidden reader started`() {
        controller.takePlayback(7L)
        playing("b1", BookType.AUDIOBOOK)
        provider.revokePlayback(7L)
        assertNull(controller.nowPlayingBook.value, "the audiobook of the cancelled Listen still plays")
    }

    @Test
    fun `a narration start that comes after the cancel is refused`() {
        provider.revokePlayback(7L)
        assertNull(controller.takePlayback(7L), "a cancelled Listen started its narration")
        assertNotNull(controller.takePlayback(null), "the user's Play is never refused")
    }

    @Test
    fun `a narration start already in flight when the Listen is cancelled is stale and alone`() {
        val ticket = controller.takePlayback(7L)
        assertTrue(controller.mayStart(ticket))
        provider.revokePlayback(7L)
        assertFalse(controller.mayStart(ticket), "the in-flight start of a cancelled Listen would still play")
        assertTrue(controller.staleStartIsAlone(), "nothing else started: its half-started service is its own to take down")
    }

    @Test
    fun `an audiobook start that comes after the cancel is refused too`() {
        val first = controller.takePlayback(7L)
        provider.revokePlayback(7L)
        assertFalse(controller.mayStart(first))
        assertNull(controller.takePlayback(7L))
        // an owner after it is a newer Listen
        assertNotNull(controller.takePlayback(8L))
    }

    @Test
    fun `a cancel never stops playback the user started`() {
        val own = controller.takePlayback(null)
        playing("b1")
        provider.revokePlayback(7L)
        assertEquals("b1", controller.nowPlayingBook.value?.bookUuid, "the Play of the user was stopped by a cancel")
        assertTrue(controller.mayStart(own))
        assertNull(controller.playbackOwner)
    }

    @Test
    fun `a Listen for book A then a Play of the user for book B leaves B playing`() {
        val listen = controller.takePlayback(7L)
        playing("A")
        val user = controller.takePlayback(null)
        playing("B")
        provider.revokePlayback(7L) // the Listen is displaced by the open of B
        assertEquals("B", controller.nowPlayingBook.value?.bookUuid, "the Play of the user was stopped")
        assertTrue(controller.mayStart(user))
        assertFalse(controller.mayStart(listen), "the Listen's start must not go on over B")
        assertFalse(controller.staleStartIsAlone(), "somebody else started: the stale start leaves the service alone")
    }

    @Test
    fun `a start of anybody else replaces the owner and makes the older start stale`() {
        val listen = controller.takePlayback(7L)
        controller.takePlayback(null)
        assertFalse(controller.mayStart(listen))
        assertNull(controller.playbackOwner)
    }

    @Test
    fun `a chapter hand-over keeps its playback owner and is refused after Stop`() {
        val player = mockk<MediaOverlayPlayer>(relaxed = true)
        val first = assertNotNull(controller.takePlayback(7L, player))
        val reader = AndroidAudioController(mockk(relaxed = true), player, controller, InitialAudioPosition(null, null))
        try {
            reader.continueToChapter("ch2.xhtml")
            assertEquals(7L, provider.playbackOwner)
            val ticket = assertNotNull(controller.currentStartTicket(player))
            assertFalse(controller.mayStart(first))
            controller.stop()
            reader.continueToChapter("ch2.xhtml")
            verify(exactly = 1) { player.play(any(), "", null, null, any()) }
            verify(exactly = 1) { player.play(any(), "", null, null, ticket) }
        } finally {
            reader.close()
        }
    }

    @Test
    fun `Stop invalidates a pending narration even when followed by its revoke`() {
        val pending = assertNotNull(controller.takePlayback(7L))
        controller.stop()
        provider.revokePlayback(7L)

        assertFalse(controller.mayStart(pending))
        assertTrue(controller.staleStartIsAlone())
        val next = assertNotNull(controller.takePlayback(8L))
        assertTrue(controller.mayStart(next))
        assertFalse(controller.staleStartIsAlone())
    }

    @Test
    fun `chapter end Listen passes the same ticket that its cancellation invalidates`() {
        val player = mockk<MediaOverlayPlayer>(relaxed = true)
        val reader = AndroidAudioController(mockk(relaxed = true), player, controller, InitialAudioPosition(null, null))
        try {
            reader.pausedAtChapterEnd("ch2.xhtml")
            reader.startingFor(7L) { reader.togglePlayback() }
            val tickets = mutableListOf<Long>()
            verify(exactly = 1) { player.play(any(), "", null, null, capture(tickets)) }
            val ticket = tickets.single()
            assertEquals(7L, provider.playbackOwner)
            assertTrue(controller.mayStart(ticket))
            provider.revokePlayback(7L)
            assertFalse(controller.mayStart(ticket))
        } finally {
            reader.close()
        }
    }

    @Test
    fun `a fragment Play by the user prevents stale Listen cleanup from stopping it`() {
        val stale = assertNotNull(controller.takePlayback(7L))
        provider.revokePlayback(7L)
        val player = mockk<MediaOverlayPlayer>(relaxed = true)
        val reader = AndroidAudioController(mockk(relaxed = true), player, controller, InitialAudioPosition(null, null))
        try {
            reader.playFromFragment("sentence1", "ch2.xhtml")
            val tickets = mutableListOf<Long>()
            verify(exactly = 1) { player.play(any(), "sentence1", null, null, capture(tickets)) }

            assertTrue(controller.mayStart(tickets.single()))
            assertNull(provider.playbackOwner)
            assertFalse(controller.mayStart(stale))
            assertFalse(controller.staleStartIsAlone())
        } finally {
            reader.close()
        }
    }

    @Test
    fun `the mini-player Play the notification the device voice and an audiobook each clear the owner`() {
        controller.takePlayback(7L)
        controller.play()
        assertNull(controller.playbackOwner, "the mini-player's Play kept the Listen's owner")

        controller.takePlayback(7L)
        controller.prepareForTtsPlayback("Book", null, null)
        assertNull(controller.playbackOwner, "the device voice taking the service kept the Listen's owner")

        controller.takePlayback(7L)
        controller.takeServiceFromNarration()
        assertNull(controller.playbackOwner, "an audiobook or Android Auto taking the service kept the Listen's owner")

        controller.takePlayback(7L)
        controller.stop()
        assertNull(controller.playbackOwner, "a stop kept the owner")
    }
}
