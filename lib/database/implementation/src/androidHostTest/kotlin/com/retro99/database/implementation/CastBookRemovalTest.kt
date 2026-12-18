package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import kotlin.test.Test
import kotlin.test.assertEquals

/** Cast rows are derived from the local copy of a book: they leave with it, and no other book's rows are touched. */
class CastBookRemovalTest {
    private fun <T> withDb(block: (AppDatabase) -> T): T {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        return try {
            AppDatabase.Schema.create(driver)
            block(AppDatabase(driver))
        } finally {
            driver.close()
        }
    }

    private fun AppDatabase.castFor(bookId: String) {
        castQueries.upsertCastCharacter(bookId, 1, "Anne", "Anne", "Female", null, "kokoro:3", 1)
        castQueries.upsertCastQuote(bookId, "c1.xhtml", 10, 40, 1, 1.0, "user")
        castQueries.upsertCastQuote(bookId, "c1.xhtml", 50, 70, null, 0.0, "rules")
        castQueries.markCastChapterDone(bookId, "c1.xhtml", 2)
    }

    private fun AppDatabase.castRows(bookId: String) = listOf(
        castQueries.selectCastCharacters(bookId).executeAsList().size,
        castQueries.selectCastQuotes(bookId, "c1.xhtml").executeAsList().size,
        castQueries.selectCastChapters(bookId).executeAsList().size,
    )

    @Test fun `deleting a book from the device deletes its cast characters quotes and corrections and keeps other books`() = withDb { db ->
        db.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = "gone", title = "Gone", addedAt = "2026-11-14T00:00:00Z"))
        db.castFor("gone")
        db.castFor("kept")

        db.deleteBookFromDeviceRows("gone")

        assertEquals(listOf(0, 0, 0), db.castRows("gone"))
        assertEquals(listOf(1, 2, 1), db.castRows("kept"))
    }

    @Test fun `a merge drops the cast rows of the book that was merged away`() = withDb { db ->
        listOf("from", "into").forEach { db.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = it, title = it, addedAt = "2026-11-14T00:00:00Z")) }
        db.castFor("from")
        db.castFor("into")

        db.mergeLibraryBookRows(fromId = "from", intoId = "into")

        assertEquals(listOf(0, 0, 0), db.castRows("from"))
        assertEquals(listOf(1, 2, 1), db.castRows("into"))
    }

    @Test fun `a merge into a book with no cast moves the merged-away cast over with its corrections`() = withDb { db ->
        listOf("from", "into").forEach { db.upsertLibraryBookRow(LibraryBookEntity(libraryBookId = it, title = it, addedAt = "2026-11-14T00:00:00Z")) }
        db.castFor("from")

        db.mergeLibraryBookRows(fromId = "from", intoId = "into")

        assertEquals(listOf(0, 0, 0), db.castRows("from"))
        assertEquals(listOf(1, 2, 1), db.castRows("into"))
        assertEquals("user", db.castQueries.selectCastQuotes("into", "c1.xhtml").executeAsList().first().source)
    }
}
