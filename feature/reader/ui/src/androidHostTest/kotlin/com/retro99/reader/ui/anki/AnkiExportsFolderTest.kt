package com.retro99.reader.ui.anki

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AnkiExportsFolderTest {

    private val exports: File = Files.createTempDirectory("anki-exports").toFile()
    private val now = 1_800_000_000_000L

    @AfterTest
    fun tearDown() {
        exports.deleteRecursively()
    }

    private fun deck(run: String, name: String, ageMs: Long): File = File(File(exports, run).apply { mkdirs() }, name).apply {
        writeText("deck")
        setLastModified(now - ageMs)
        parentFile.setLastModified(now - ageMs)
    }

    @Test
    fun `starting a run does not delete a deck made a moment ago that may be open in a share sheet`() {
        val recent = deck("anki-a", "Book.apkg", ageMs = 60_000)

        deleteOldDecks(exports, now)

        assertTrue(recent.exists(), "a deck of the last day stays")
    }

    @Test
    fun `a recent deck of an earlier version of the app, loose in the folder, stays too`() {
        val loose = File(exports, "Book.apkg").apply { writeText("deck"); setLastModified(now - 60_000) }
        val looseOld = File(exports, "Old.apkg").apply { writeText("deck"); setLastModified(now - DECK_KEEP_MS - 1_000) }

        deleteOldDecks(exports, now)

        assertTrue(loose.exists())
        assertFalse(looseOld.exists())
    }

    @Test
    fun `decks and half written decks older than a day are removed with their folders`() {
        val old = deck("anki-old", "Book.apkg", ageMs = DECK_KEEP_MS + 1_000)
        val part = deck("anki-part", "Book.apkg.part", ageMs = DECK_KEEP_MS + 1_000)
        val recent = deck("anki-new", "Book.apkg", ageMs = 1_000)

        deleteOldDecks(exports, now)

        assertFalse(old.exists())
        assertFalse(old.parentFile.exists(), "the run's folder goes with its deck")
        assertFalse(part.exists())
        assertTrue(recent.exists())
    }

    @Test
    fun `other files of the exports folder are never touched`() {
        val text = File(exports, "notes.md").apply { writeText("x"); setLastModified(now - 10 * DECK_KEEP_MS) }
        val nested = File(File(exports, "keep").apply { mkdirs() }, "other.txt").apply { writeText("x"); setLastModified(now - 10 * DECK_KEEP_MS) }

        deleteOldDecks(exports, now)

        assertTrue(text.exists())
        assertTrue(nested.exists())
    }

    @Test
    fun `every run writes its deck in a folder of its own under the name the person sees`() {
        val first = deckFile(exports, "anki-1", "Book words.apkg")
        val second = deckFile(exports, "anki-2", "Book words.apkg")

        assertEquals("Book words.apkg", first.name)
        assertEquals("Book words.apkg", second.name)
        assertNotEquals(first, second)
        assertEquals(exports, first.parentFile.parentFile)
    }
}
