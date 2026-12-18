package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals

/** The cast tables (migration 62): characters, quotes and chapter progress of one book. */
class CastDatabaseTest {
    private fun <T> withDb(block: (AppDatabase, JdbcSqliteDriver) -> T): T {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        return try {
            AppDatabase.Schema.create(driver)
            block(AppDatabase(driver), driver)
        } finally {
            driver.close()
        }
    }

    @Test fun `migration 62 creates the cast tables on a database at the previous version`() = withDb { _, driver ->
        driver.execute(null, "DROP TABLE cast_character", 0)
        driver.execute(null, "DROP TABLE cast_quote", 0)
        driver.execute(null, "DROP TABLE cast_chapter", 0)
        AppDatabase.Schema.migrate(driver, 62, 63)
        val db = AppDatabase(driver)
        db.castQueries.upsertCastCharacter("b", 1, "Elizabeth", "Elizabeth|Lizzy", "Female", null, null, 0)
        assertEquals(1, db.castQueries.selectCastCharacters("b").executeAsList().size)
        // Columns, defaults, keys: the migrated tables are the ones a new database gets.
        assertSchemaIsLatest(driver)
    }

    @Test fun `the cast tables default to an unknown gender an unlocked voice a rules quote and revision 1`() = withDb { db, driver ->
        driver.execute(null, "INSERT INTO cast_character(book_id, character_id, name, aliases) VALUES ('b', 1, 'Anne', 'Anne')", 0)
        driver.execute(null, "INSERT INTO cast_quote(book_id, chapter_href, start_offset, end_offset) VALUES ('b', 'c.xhtml', 1, 5)", 0)
        driver.execute(null, "INSERT INTO cast_chapter(book_id, chapter_href) VALUES ('b', 'c.xhtml')", 0)
        val person = db.castQueries.selectCastCharacters("b").executeAsOne()
        assertEquals("Unknown", person.gender)
        assertEquals(0L, person.voice_locked)
        assertEquals(null, person.voice_id)
        val quote = db.castQueries.selectCastQuotes("b", "c.xhtml").executeAsOne()
        assertEquals(0.0, quote.confidence)
        assertEquals("rules", quote.source)
        assertEquals(null, quote.character_id)
        assertEquals(1L, db.castQueries.selectCastChapters("b").executeAsOne().revision)
    }

    @Test fun `quotes characters and progress round trip and a rerun keeps user corrections`() = withDb { db, _ ->
        val q = db.castQueries
        q.upsertCastCharacter("b", 1, "Mr. Darcy", "Mr. Darcy|Darcy", "Male", null, "kokoro:11", 1)
        q.upsertCastQuote("b", "ch1.xhtml", 10, 40, 1, 0.9, "rules")
        q.upsertCastQuote("b", "ch1.xhtml", 50, 70, 1, 1.0, "user")
        q.upsertCastQuote("b", "ch1.xhtml", 80, 99, null, 0.0, "rules")
        q.markCastChapterDone("b", "ch1.xhtml", 1)
        assertEquals(3, q.selectCastQuotes("b", "ch1.xhtml").executeAsList().size)
        q.deleteCastQuotesForChapter("b", "ch1.xhtml")
        assertEquals(listOf("user"), q.selectCastQuotes("b", "ch1.xhtml").executeAsList().map { it.source })
        q.setCastVoice("kokoro:12", 1, "b", 1)
        assertEquals("kokoro:12", q.selectCastCharacters("b").executeAsOne().voice_id)
        assertEquals(1, q.selectCastChapters("b").executeAsList().size)
        q.deleteCastForBook("b"); q.deleteCastCharactersForBook("b"); q.deleteCastChaptersForBook("b")
        assertEquals(0, q.selectCastCharacters("b").executeAsList().size)
    }
}
