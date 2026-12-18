package com.retro99.reader.ui.playback

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ListeningSessionTest {
    @Test
    fun `metadata changes keep the session while a new source or server replaces it`() {
        val book = NowPlayingInfo("library", "book", BookType.READALOUD, "Book", null)
        assertEquals(book.listeningSession, book.copy(bookTitle = "New title", coverUrl = "cover").listeningSession)
        assertNotEquals(book.listeningSession, book.copy(source = ListeningSource.ReadAloud).listeningSession)
        assertNotEquals(book.listeningSession, book.copy(serverId = "other-library").listeningSession)
    }

    @Test
    fun `each source reads its own speed preference`() {
        val settings = ReaderSettingsDomainModel(audiobookSpeed = 1.25f, playbackSpeed = 1.5f, ttsRate = 2f)
        assertEquals(1.25f, ListeningSource.Audiobook.speedSetting.read(settings))
        assertEquals(1.5f, ListeningSource.Narration.speedSetting.read(settings))
        assertEquals(2f, ListeningSource.ReadAloud.speedSetting.read(settings))
    }
}
