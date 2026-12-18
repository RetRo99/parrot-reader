package com.retro99.parrot.dropbox

import com.github.michaelbull.result.Ok
import com.retro99.books.data.EpubMetadata
import com.retro99.books.data.EpubMetadataExtractor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A downloaded Dropbox file whose metadata names no title (most PDFs) must not rename the book: the web
 * reports "Untitled" and a phone may report the copy's own file name, and the shelf, book page and
 * Continue reading card would then show that (web Dropbox check 2026-11-03).
 */
class AppDropboxDeviceTitleTest {
    private fun deviceReporting(title: String) = AppDropboxDevice(
        downloaderSource = lazy { error("unused") },
        extractorSource = lazy {
            object : EpubMetadataExtractor {
                override suspend fun extractMetadata(filePath: String) =
                    Ok(EpubMetadata(title, author = null, description = null, coverBytes = null, hasMediaOverlays = false, publicationDate = null))
            }
        },
        coversSource = lazy { error("unused") },
        preparedAudioSource = lazy { error("unused") },
        forgetSource = lazy { error("unused") },
        linksSource = lazy { error("unused") },
    )

    @Test
    fun `the web's Untitled for a PDF with no title is no title`() = runTest {
        assertNull(deviceReporting("Untitled").metadata("b1", "/reader/b1_ebook.pdf")?.title)
    }

    @Test
    fun `the copy's own file name is no title`() = runTest {
        assertNull(deviceReporting("b1_ebook").metadata("b1", "/data/ebooks/b1_ebook.pdf")?.title)
    }

    @Test
    fun `a title the file names is kept`() = runTest {
        assertEquals("Pride and Prejudice", deviceReporting(" Pride and Prejudice ").metadata("b1", "/reader/b1_ebook.pdf")?.title)
    }
}
