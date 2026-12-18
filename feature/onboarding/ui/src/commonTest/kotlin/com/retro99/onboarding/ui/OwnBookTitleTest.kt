package com.retro99.onboarding.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Ready card's title for a file the person added (QA-BUG-2876). */
class OwnBookTitleTest {
    @Test
    fun `the books own title wins over the file name`() = assertEquals("Moby Dick", ownBookTitle("Moby Dick", "a2-reader.epub"))

    @Test
    fun `a blank library title falls back to the file name`() = assertEquals("a2 reader", ownBookTitle("  ", "a2-reader.epub"))

    @Test
    fun `no library title shows the file name without extension and with underscores and hyphens as spaces`() {
        assertEquals("a2 reader", ownBookTitle(null, "a2-reader.epub"))
        assertEquals("my book two", ownBookTitle(null, "my_book-two.pdf"))
    }

    @Test
    fun `a name with no extension is kept and a name that is all extension stays as it is`() {
        assertEquals("notes", ownBookTitle(null, "notes"))
        assertEquals(".epub", ownBookTitle(null, ".epub"))
    }
}
