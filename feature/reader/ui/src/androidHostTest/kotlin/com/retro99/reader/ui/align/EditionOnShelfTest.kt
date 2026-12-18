package com.retro99.reader.ui.align

import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditionOnShelfTest {
    private val file = File.createTempFile("edition", ".epub").apply { deleteOnExit() }

    @Test
    fun `a known book with its file is on the shelf`() = assertTrue(editionOnShelf(known = true, deleted = false, file = file))

    @Test
    fun `a deleted or unknown book is not`() {
        assertFalse(editionOnShelf(known = true, deleted = true, file = file))
        assertFalse(editionOnShelf(known = false, deleted = false, file = file))
    }

    @Test
    fun `a book whose file is gone is not on the shelf even when its row is`() {
        assertFalse(editionOnShelf(known = true, deleted = false, file = null))
        assertFalse(editionOnShelf(known = true, deleted = false, file = File(file.parentFile, "missing-edition.epub")))
    }

    /** Round 1 looked only for an ebook file and removed the records of real editions: the edition is a read-aloud file. */
    @Test
    fun `the edition file is looked up as a read-aloud file first and an ebook file second`() = runBlocking {
        val asked = mutableListOf<BookType>()
        fun lookup(vararg stored: Pair<BookType, String>): suspend (BookType) -> String? = { type -> asked += type; stored.toMap()[type] }
        assertEquals(File("/b/n.epub"), editionFile(lookup(BookType.READALOUD to "/b/n.epub")))
        assertEquals(File("/b/e.epub"), editionFile(lookup(BookType.EBOOK to "/b/e.epub")))
        asked.clear()
        assertEquals(File("/b/n.epub"), editionFile(lookup(BookType.READALOUD to "/b/n.epub", BookType.EBOOK to "/b/e.epub")))
        assertEquals(listOf(BookType.READALOUD), asked, "the read-aloud file wins without asking for more")
        assertNull(editionFile(lookup()))
    }
}
