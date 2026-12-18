package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResumeNeedsDownloadTest {
    private val resume = "shelf"

    @Test
    fun anUncachedServerEbookFromResumeGoesToItsDetails() = runTest {
        assertTrue(resumeNeedsDownloadFirst(resume, BookType.EBOOK, { true }, { false }))
    }

    @Test
    fun aCachedServerEbookOpensTheReader() = runTest {
        assertFalse(resumeNeedsDownloadFirst(resume, BookType.EBOOK, { true }, { true }))
    }

    @Test
    fun aLibraryBookOpensTheReader() = runTest {
        assertFalse(resumeNeedsDownloadFirst(resume, BookType.EBOOK, { false }, { false }))
    }

    @Test
    fun anAudiobookOpensThePlayerWithoutAnyLookup() = runTest {
        assertFalse(resumeNeedsDownloadFirst(resume, BookType.AUDIOBOOK, { error("lookup") }, { error("lookup") }))
    }

    @Test
    fun otherEntryPointsDoNoLookup() = runTest {
        var lookups = 0
        assertFalse(resumeNeedsDownloadFirst(null, BookType.EBOOK, { lookups++; true }, { lookups++; false }))
        assertEquals(0, lookups)
    }
}
