package com.retro99.home.ui.home

import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookType
import com.retro99.home.ui.navigation.HomeDestination
import com.retro99.home.ui.navigation.ListenPhase
import com.retro99.home.ui.navigation.ListenRequest
import kotlin.test.Test
import kotlin.test.assertEquals

/** dfix-play-stuck: the Continue card's Play shows it is busy from the tap until the voice is heard. */
class ContinueListenBusyTest {
    private val book = HomeBook("s", "b", BookType.EBOOK, "Emma", null, "Jane Austen", 0.3, null, BookReadingState.Started, 9)

    private fun request(
        phase: ListenPhase,
        uuid: String = "b",
        seen: Boolean = false,
    ) = ListenRequest(1, HomeDestination.Reader("s", uuid, BookType.EBOOK, listenMode = true), phase, playbackSeen = seen)

    @Test
    fun `busy while the request checks loads or waits for the voice`() {
        for (phase in listOf(ListenPhase.Checking, ListenPhase.Loading, ListenPhase.Started)) {
            assertEquals(true, continueListenBusy(request(phase), book), "$phase")
        }
    }

    @Test
    fun `idle with no request or once it ended`() {
        assertEquals(false, continueListenBusy(null, book))
        for (phase in listOf(ListenPhase.Failed, ListenPhase.Cancelled, ListenPhase.Done)) {
            assertEquals(false, continueListenBusy(request(phase), book), "$phase")
        }
    }

    @Test
    fun `idle once the mini-player shows the playback`() {
        assertEquals(false, continueListenBusy(request(ListenPhase.Started, seen = true), book))
    }

    @Test
    fun `idle when the request is for another book`() {
        assertEquals(false, continueListenBusy(request(ListenPhase.Loading, uuid = "other"), book))
        assertEquals(false, continueListenBusy(request(ListenPhase.Loading), null))
    }
}
