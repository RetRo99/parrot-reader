package com.retro99.books.data

import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.DOCUMENT_EXTENSIONS
import com.retro99.books.domain.model.pickerExtensions
import com.retro99.mobi.api.DocumentFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocumentFileTest {
    @Test
    fun `the picker offers exactly the extensions the converter takes`() {
        assertEquals(DocumentFile.EXTENSIONS.sorted(), DOCUMENT_EXTENSIONS.sorted())
        assertTrue(DOCUMENT_EXTENSIONS.all { it in pickerExtensions(setOf(BookKind.EPUB)) })
        assertTrue(DOCUMENT_EXTENSIONS.none { it in pickerExtensions(setOf(BookKind.PDF, BookKind.COMIC)) })
    }

    @Test
    fun `a name is a document name by its last extension in any case`() {
        assertTrue(DocumentFile.isNamed("Book.FB2"))
        assertTrue(DocumentFile.isNamed("book.fb2.zip"))
        assertTrue(!DocumentFile.isNamed("book.epub"))
        assertTrue(!DocumentFile.isNamed("txt"))
        assertTrue(!DocumentFile.isNamed(null))
    }
}
