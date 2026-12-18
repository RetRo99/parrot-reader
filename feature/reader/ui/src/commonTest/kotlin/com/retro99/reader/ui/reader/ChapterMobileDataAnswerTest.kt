package com.retro99.reader.ui.reader

import com.retro99.base.network.MobileDataAnswers
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0343: the reader's chapter and Dropbox whole-book asks honour the app run's "Download now" answer (the shared Session). */
class ChapterMobileDataAnswerTest {
    @AfterTest fun forgetAnswers() = MobileDataAnswers.Session.reset()

    @Test
    fun `both asks still ask before any answer`() {
        assertFalse(mobileDataAcceptedFor(ChapterDownloadAsk.CHAPTER, confirmedNow = false))
        assertFalse(mobileDataAcceptedFor(ChapterDownloadAsk.DROPBOX_BOOK, confirmedNow = false))
    }

    @Test
    fun `a confirmed ask goes ahead`() {
        assertTrue(mobileDataAcceptedFor(ChapterDownloadAsk.CHAPTER, confirmedNow = true))
    }

    @Test
    fun `an answered chapter ask does not ask again but the Dropbox book still does`() {
        rememberMobileDataAnswer(ChapterDownloadAsk.CHAPTER)
        assertTrue(mobileDataAcceptedFor(ChapterDownloadAsk.CHAPTER, confirmedNow = false))
        assertFalse(mobileDataAcceptedFor(ChapterDownloadAsk.DROPBOX_BOOK, confirmedNow = false))
    }

    @Test
    fun `an answered Dropbox book ask does not ask again`() {
        rememberMobileDataAnswer(ChapterDownloadAsk.DROPBOX_BOOK)
        assertTrue(mobileDataAcceptedFor(ChapterDownloadAsk.DROPBOX_BOOK, confirmedNow = false))
    }

    @Test
    fun `reset forgets the answers so tests do not leak`() {
        rememberMobileDataAnswer(ChapterDownloadAsk.CHAPTER)
        MobileDataAnswers.Session.reset()
        assertFalse(mobileDataAcceptedFor(ChapterDownloadAsk.CHAPTER, confirmedNow = false))
    }
}
