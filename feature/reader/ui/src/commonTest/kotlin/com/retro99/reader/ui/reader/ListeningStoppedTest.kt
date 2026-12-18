package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.publication.PublicationState
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ListeningStoppedTest {
    private val book = StoppedListening(
        serverId = "local",
        bookUuid = "pride",
        bookType = BookType.EBOOK,
        bookTitle = "Pride and Prejudice",
        source = ListenSource.DEVICE_VOICE,
    )

    @AfterTest
    fun forget() {
        ListeningStopped.take(book.bookUuid)
    }

    @Test
    fun `closing the reader while listening on the web holds the stopped book`() {
        ListeningStopped.readerClosing(listeningEnds = true, wasListening = true, book = book)

        assertEquals(book, ListeningStopped.book.value)
    }

    @Test
    fun `closing the reader while listening on the apps holds nothing`() {
        ListeningStopped.readerClosing(listeningEnds = false, wasListening = true, book = book)

        assertNull(ListeningStopped.book.value)
    }

    @Test
    fun `closing the reader while paused holds nothing`() {
        ListeningStopped.readerClosing(listeningEnds = true, wasListening = false, book = book)

        assertNull(ListeningStopped.book.value)
    }

    @Test
    fun `resume takes the stopped book with its source once`() {
        ListeningStopped.readerClosing(listeningEnds = true, wasListening = true, book = book)

        assertTrue(ListeningStopped.isHeld("pride"))
        assertFalse(ListeningStopped.isHeld("emma"))
        assertEquals(ListenSource.DEVICE_VOICE, ListeningStopped.take("pride")?.source)
        assertNull(ListeningStopped.book.value)
        assertNull(ListeningStopped.take("pride"))
    }

    @Test
    fun `opening another book forgets the held entry and gets nothing`() {
        ListeningStopped.readerClosing(listeningEnds = true, wasListening = true, book = book)

        assertNull(ListeningStopped.take("emma"))
        assertNull(ListeningStopped.book.value)
        assertFalse(ListeningStopped.isHeld("pride"))
        assertNull(ListeningStopped.take("pride"))
    }

    @Test
    fun `sign out or a profile switch clears the entry`() {
        ListeningStopped.readerClosing(listeningEnds = true, wasListening = true, book = book)

        ListeningStopped.clear()

        assertNull(ListeningStopped.book.value)
        assertFalse(ListeningStopped.isHeld("pride"))
    }

    @Test
    fun `the notice is claimed once per stop`() {
        ListeningStopped.readerClosing(listeningEnds = true, wasListening = true, book = book)

        assertTrue(ListeningStopped.claimNotice())
        assertFalse(ListeningStopped.claimNotice())

        ListeningStopped.readerClosing(listeningEnds = true, wasListening = true, book = book)
        assertTrue(ListeningStopped.claimNotice())
    }

    @Test
    fun `the device voice starts once the saved page is open and a voice is there`() {
        val opening = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "pride")
        val open = opening.copy(
            publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = position),
        )

        assertFalse(canStartListeningOnOpen(ListenSource.DEVICE_VOICE, opening.copy(isTtsReadAloud = true)))
        assertFalse(canStartListeningOnOpen(ListenSource.DEVICE_VOICE, open))
        assertTrue(canStartListeningOnOpen(ListenSource.DEVICE_VOICE, open.copy(isTtsReadAloud = true)))
    }

    @Test
    fun `narration starts once its player is ready`() {
        val opening = ReaderViewState(bookType = BookType.READALOUD, bookUuid = "narrated")

        assertFalse(canStartListeningOnOpen(ListenSource.NARRATION, opening))
        assertTrue(canStartListeningOnOpen(ListenSource.NARRATION, opening.copy(isAudioPlayerReady = true)))
    }

    private val position = PositionUiModel(
        createdAt = null, href = "c3.xhtml", type = "application/xhtml+xml", title = "Chapter 3",
        progression = 0.4, position = 12, totalProgression = 0.34, chapterIndex = 2, totalChapters = 12,
    )
}
