package com.retro99.reader.domain.cast

import com.retro99.database.api.cast.CastCharacterEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CastJobUpgradeTest {
    private val ch = "OEBPS/ch2.xhtml"

    private fun novel(): List<Pair<String, String>> {
        fun para(i: Int) = "“Good morning, Mr. Darcy,” said Elizabeth. He bowed.\n“Good morning,” said Mr. Darcy to Elizabeth number $i."
        val body = (1..12).joinToString("\n") { para(it) }
        return listOf("OEBPS/ch1.xhtml" to body, ch to "She said nothing.\n“Indeed,” cried Elizabeth, “I am sure.”\n“And I,” replied Mr. Darcy. Mr. Darcy bowed to Elizabeth and she smiled.")
    }

    /** A cast as an older revision left it: ids moved out of the finder's range, chapters at the previous revision. */
    private suspend fun oldCast(book: FakeBook, db: FakeCastDatabase) {
        CastJob(book, book, db, book).run("b", "f.epub")
        val moved = db.people.map { it.copy(id = it.id + 100) }
        db.people.clear(); db.people += moved
        db.quotes.values.forEach { rows -> for (i in rows.indices) rows[i] = rows[i].copy(characterId = rows[i].characterId?.plus(100)) }
        db.done.keys.toList().forEach { db.done[it] = (CastJob.RULES_REVISION - 1) * CastJob.REVISION_STEP }
    }

    @Test fun `a revision upgrade finds the names again and keeps ids voices and locks`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        oldCast(book, db)
        val darcy = db.people.first { "Darcy" in it.name }
        val lizzy = db.people.first { it.name.startsWith("Elizabeth") }
        db.people[db.people.indexOf(darcy)] = darcy.copy(voiceId = "v-darcy", voiceLocked = true)
        db.people[db.people.indexOf(lizzy)] = lizzy.copy(voiceId = "v-auto")
        db.people += CastCharacterEntity(500, "Ghost Nobody", setOf("Ghost Nobody"), "Unknown", null, "v-ghost", false)
        db.people += CastCharacterEntity(501, "Old Friend", setOf("Old Friend"), "Unknown", null, "v-friend", true)
        CastJob(book, book, db, book).run("b", "f.epub")
        assertTrue(db.people.none { it.id == 500L }, "a person nobody names and nobody chose is gone")
        assertTrue(db.people.any { it.id == 501L }, "a locked voice keeps its person")
        val d = db.people.single { "Darcy" in it.name }
        assertEquals(darcy.id, d.id)
        assertEquals("v-darcy", d.voiceId); assertTrue(d.voiceLocked)
        val l = db.people.single { it.name.startsWith("Elizabeth") }
        assertEquals(lizzy.id, l.id)
        assertEquals("v-auto", l.voiceId)
        assertTrue(db.done.values.all { it >= CastJob.RULES_REVISION * CastJob.REVISION_STEP })
    }

    @Test fun `a user correction survives an upgrade attached to the same person`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        oldCast(book, db)
        val darcy = db.people.first { "Darcy" in it.name }
        val first = db.quotes.getValue(ch).first()
        db.correctQuote("b", ch, first.copy(characterId = darcy.id, source = "user"))
        db.done[ch] = (CastJob.RULES_REVISION - 1) * CastJob.REVISION_STEP + 1
        CastJob(book, book, db, book).run("b", "f.epub")
        val kept = db.quotes.getValue(ch).first { it.start == first.start }
        assertEquals("user", kept.source)
        assertEquals(darcy.id, kept.characterId)
        assertTrue(db.people.any { it.id == darcy.id && "Darcy" in it.name })
    }

    @Test fun `a person with a user correction stays even when the new rules do not name them`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        oldCast(book, db)
        db.people += CastCharacterEntity(600, "Ghost Nobody", setOf("Ghost Nobody"), "Unknown", null, null, false)
        val first = db.quotes.getValue(ch).first()
        db.correctQuote("b", ch, first.copy(characterId = 600, source = "user"))
        CastJob(book, book, db, book).run("b", "f.epub")
        assertTrue(db.people.any { it.id == 600L })
        assertEquals(600L, db.quotes.getValue(ch).first { it.start == first.start }.characterId)
    }

    @Test fun `a book at today's revision is not renamed`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        CastJob(book, book, db, book).run("b", "f.epub")
        db.people += CastCharacterEntity(500, "Ghost Nobody", setOf("Ghost Nobody"), "Unknown", null, null, false)
        CastJob(book, book, db, book).run("b", "f.epub")
        assertTrue(db.people.any { it.id == 500L })
    }
}
