package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.DownloadState
import com.retro99.translations.StringRes
import resources.translations.books_detail_action_read
import resources.translations.books_detail_action_listen
import resources.translations.book_detail_continue_reading
import resources.translations.book_detail_continue_listening
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BookDetailPrimaryActionTest {
    @Test fun unreadTextReads() = assertEquals(StringRes.books_detail_action_read,
        detailOpenActionLabel(BookType.EBOOK, false, 0))
    @Test fun startedTextContinues() = assertEquals(StringRes.book_detail_continue_reading,
        detailOpenActionLabel(BookType.EBOOK, false, 35))
    @Test fun finishedTextReadsAgain() = assertEquals(StringRes.books_detail_action_read,
        detailOpenActionLabel(BookType.EBOOK, true, 100))
    @Test fun audioListens() {
        assertEquals(StringRes.books_detail_action_listen, detailOpenActionLabel(BookType.AUDIOBOOK, false, 0))
        assertEquals(StringRes.book_detail_continue_listening, detailOpenActionLabel(BookType.AUDIOBOOK, false, 35))
        assertEquals(StringRes.books_detail_action_listen, detailOpenActionLabel(BookType.AUDIOBOOK, true, 100))
    }
    @Test fun narratedTextReadsWithSoftListen() {
        assertEquals(StringRes.book_detail_continue_reading, detailOpenActionLabel(BookType.READALOUD, false, 35))
        val narrated = media(BookType.READALOUD, open = true)
        assertEquals(listOf(narrated, narrated), detailActionMedia(listOf(narrated)))
    }
    @Test fun cloudOnlyDownloadsBeforeOpening() {
        val cloud = media(BookType.EBOOK, open = false)
        assertEquals(listOf(cloud), detailActionMedia(listOf(cloud)))
        assertEquals(false, cloud.canOpen)
        assertEquals(true, cloud.canDownload)
    }
    @Test fun noFileHasNoPrimaryMedia() = assertNull(detailActionMedia(emptyList()).firstOrNull())
    @Test fun localAudioWinsOverUnavailableText() {
        val audio = media(BookType.AUDIOBOOK, open = true)
        assertEquals(audio, detailActionMedia(listOf(media(BookType.EBOOK, false), audio)).first())
    }
    private fun media(type: BookType, open: Boolean) = DetailMedia(type,
        if (open) DownloadState.Cached else DownloadState.Idle, null, open, !open, false, false, false)
}
