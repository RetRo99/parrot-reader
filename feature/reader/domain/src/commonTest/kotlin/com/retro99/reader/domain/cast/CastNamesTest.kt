package com.retro99.reader.domain.cast

import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastQuoteEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** BUG-4: the people Cast lists are people, once each, and the count is the list. */
class CastNamesTest {
    private fun names(text: String) = CastNameFinder.find(text).first.map { it.name }

    private val story = buildString {
        repeat(5) {
            append("Elizabeth walked to Meryton with Jane. She was in Meryton, where she met Miss Lucas, and she stayed at Netherfield. ")
            append("Elizabeth met the Lucases, and she smiled. Jane said, \"Hm.\" \"Yes,\" said Lizzy. \"No,\" said Elizabeth to Jane. ")
            append("Her Ladyship said nothing. Lady Catherine de Bourgh sat down and she said, \"Hm.\" Lady Catherine looked at Jane. ")
        }
    }

    @Test fun `a place is not a person even when a he or she follows it`() {
        val found = names(story)
        assertFalse("Meryton" in found, found.toString())
        assertFalse("Netherfield" in found, found.toString())
        assertTrue("Elizabeth" in found && "Jane" in found, found.toString())
    }

    @Test fun `a pet name is the same person as the full first name`() {
        val (people, mentions) = CastNameFinder.find(story)
        val elizabeth = people.filter { "Elizabeth" in it.aliases }
        assertEquals(1, elizabeth.size, people.map { it.name }.toString())
        assertTrue("Lizzy" in elizabeth.single().aliases)
        assertTrue(mentions.count { it.characterId == elizabeth.single().id } >= 10)
    }

    @Test fun `a plural family name and a title word are not people`() {
        val found = names(story)
        assertFalse(found.any { it == "Lucases" }, found.toString())
        assertFalse(found.any { it == "Ladyship" })
    }

    @Test fun `a name with a particle in it is one person with the shorter form`() {
        val found = CastNameFinder.find(story).first.filter { "Catherine" in it.name || "Bourgh" in it.name }
        assertEquals(1, found.size, found.map { it.name }.toString())
    }

    @Test fun `the Pride and Prejudice excerpt lists no place`() {
        val found = names(CastFixtures.PRIDE_EXCERPT)
        assertTrue(found.none { it in setOf("Meryton", "Netherfield", "Longbourn", "London") }, found.toString())
    }

    @Test fun `the header counts the people the lists show`() {
        val roster = listOf(
            CastRosterEntry(CastCharacterEntity(1, "A", setOf("A"), "Female", null, null, false), null, 5),
            CastRosterEntry(CastCharacterEntity(2, "B", setOf("B"), "Male", null, null, false), null, 0),
            CastRosterEntry(CastCharacterEntity(3, "C", setOf("C"), "Male", null, null, false), null, 1),
        )
        assertEquals(listOf(1L, 3L), roster.listed().map { it.character.id })
    }

    @Test fun `This is a new person with a name the cast already has uses that person and makes no copy`() = runTest {
        val book = FakeBook(listOf("c.xhtml" to "“Hello,” said Jane."))
        val db = FakeCastDatabase()
        db.people += CastCharacterEntity(1, "Elizabeth", setOf("Elizabeth", "Lizzy"), "Female", null, null, false)
        db.saveChapter("b", "c.xhtml", listOf(CastQuoteEntity(0, 8, null, 0.0, "rules")), 1)
        val plans = CastPlanSource(book, db)
        val hit = plans.quoteAt("b", "f.epub", "c.xhtml", "", "Hello")!!
        plans.thisIs("b", "f.epub", hit, characterId = null, newName = "lizzy")
        assertEquals(1, db.people.size, db.people.map { it.name }.toString())
        assertEquals(1L, db.quotes.getValue("c.xhtml").first { it.start == hit.start }.characterId)
    }
}
