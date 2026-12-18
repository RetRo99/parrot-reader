package com.retro99.books.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** The fallback title of an own book is one rule for Android, iPhone and web (QA-BUG-2927). */
class FileNameTitleTest {
    @Test
    fun `the extension goes and underscores and hyphens become spaces`() {
        assertEquals("white whale", titleFromFileName("white-whale.pdf"))
        assertEquals("my book two", titleFromFileName("my_book-two.epub"))
    }

    @Test
    fun `a name with spaces and no extension is kept`() {
        assertEquals("Field Notes", titleFromFileName("Field Notes.pdf"))
        assertEquals("notes", titleFromFileName("notes"))
    }

    @Test
    fun `a name that is all extension stays as it is`() {
        assertEquals(".epub", titleFromFileName(".epub"))
    }

    @Test
    fun `a name of only separators keeps them`() {
        assertEquals("---", titleFromFileName("---.pdf"))
    }
}
