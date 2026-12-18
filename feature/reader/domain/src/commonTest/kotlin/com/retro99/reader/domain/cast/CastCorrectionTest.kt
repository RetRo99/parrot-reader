package com.retro99.reader.domain.cast

import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastQuoteEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "This is X": finding the quote a selection lies in, and what a correction does to the cast. */
class CastCorrectionTest {
    private val href = "OEBPS/ch1.xhtml"
    private val filler = "The rain went on and on over the fields, and nobody in the long grey house had anything more to say about the weather that day."
    private val chapter = "Elizabeth was there. $filler\n“Good morning,” said Lizzy to the room.\n$filler\nShe left.\n“Good morning,” said Jane at the door."

    private suspend fun cast(): Triple<CastPlanSource, FakeCastDatabase, CastText> {
        val book = FakeBook(listOf(href to chapter)); val db = FakeCastDatabase()
        db.people += CastCharacterEntity(1, "Elizabeth", setOf("Elizabeth"), "Female", null, null, false)
        db.people += CastCharacterEntity(2, "Lizzy", setOf("Lizzy"), "Female", null, null, false)
        db.people += CastCharacterEntity(3, "Jane", setOf("Jane"), "Female", null, null, false)
        val text = CastText.paragraphs(chapter)
        val a = text.indexOf("“Good morning,” said Lizzy"); val b = text.lastIndexOf("“Good morning,”")
        db.saveChapter("b", href, listOf(CastQuoteEntity(a, a + 15, 2, 0.9, "rules"), CastQuoteEntity(b, b + 15, 3, 0.9, "rules")), 1)
        return Triple(CastPlanSource(book, db), db, CastText)
    }

    @Test fun `a selection inside a quote finds that quote and the line before it tells two equal lines apart`() = runTest {
        val (plans, _, _) = cast()
        val first = plans.quoteAt("b", "f.epub", href, before = "", selected = "Good morning")
        assertNotNull(first)
        assertEquals(2L, first.characterId)
        val second = plans.quoteAt("b", "f.epub", href, before = "She left. “", selected = "Good morning")
        assertNotNull(second)
        assertEquals(3L, second.characterId)
    }

    @Test fun `a selection outside every quote or text that is not in the chapter finds nothing`() = runTest {
        val (plans, _, _) = cast()
        assertNull(plans.quoteAt("b", "f.epub", href, "", "She left."))
        assertNull(plans.quoteAt("b", "f.epub", href, "", "not in this book"))
        assertNull(plans.quoteAt("b", "f.epub", "other.xhtml", "", "Good morning"))
    }

    @Test fun `this is X keeps the correction as the user's and a count follows it`() = runTest {
        val (plans, db, _) = cast()
        val hit = plans.quoteAt("b", "f.epub", href, "She left. “", "Good morning")!!
        plans.thisIs("b", "f.epub", hit, characterId = 1)
        val row = db.quotes.getValue(href).first { it.start == hit.start }
        assertEquals(1L, row.characterId)
        assertEquals("user", row.source)
        assertEquals(1, db.quoteCounts("b")[1L])
    }

    @Test fun `a spelling beside the quote that the cast knew as another person is learned by the corrected one and chapters are done again`() = runTest {
        val (plans, db, _) = cast()
        val hit = plans.quoteAt("b", "f.epub", href, "", "Good morning")!!
        assertTrue(plans.thisIs("b", "f.epub", hit, characterId = 1))
        assertTrue("Lizzy" in db.people.first { it.id == 1L }.aliases, "Elizabeth now answers to Lizzy")
        assertTrue(db.people.first { it.id == 2L }.aliases.isEmpty(), "Lizzy is no longer a person of her own")
        assertTrue(db.done.isEmpty(), "the chapters are found again with the new spelling")
    }

    @Test fun `a name of a person of the other gender beside the quote is not learned as a spelling`() = runTest {
        val (plans, db, _) = cast()
        db.people[1] = db.people[1].copy(gender = "Male")
        val hit = plans.quoteAt("b", "f.epub", href, "", "Good morning")!!
        assertEquals(false, plans.thisIs("b", "f.epub", hit, characterId = 1))
        assertEquals(setOf("Elizabeth"), db.people.first { it.id == 1L }.aliases)
        assertEquals(1L, db.quotes.getValue(href).first { it.start == hit.start }.characterId, "the correction itself is kept")
    }

    @Test fun `a new person is added with the name given and the quote is theirs`() = runTest {
        val (plans, db, _) = cast()
        val hit = plans.quoteAt("b", "f.epub", href, "She left. “", "Good morning")!!
        assertTrue(plans.thisIs("b", "f.epub", hit, characterId = null, newName = "Charlotte"))
        val made = db.people.first { it.name == "Charlotte" }
        assertEquals(4L, made.id)
        assertEquals(made.id, db.quotes.getValue(href).first { it.start == hit.start }.characterId)
    }

    @Test fun `a quote nobody was found for is not shown as set to not spoken until the user sets it`() = runTest {
        val (plans, db, _) = cast()
        val first = db.quotes.getValue(href).first()
        db.quotes.getValue(href)[db.quotes.getValue(href).indexOf(first)] = first.copy(characterId = null, confidence = 0.0)
        val hit = plans.quoteAt("b", "f.epub", href, "", "Good morning")!!
        assertEquals(false, hit.byUser, "the cast just did not know who says it")
        plans.thisIs("b", "f.epub", hit, characterId = null)
        assertEquals(true, plans.quoteAt("b", "f.epub", href, "", "Good morning")!!.byUser, "now it is the user's choice")
    }

    @Test fun `not spoken marks the quote as nobody's and keeps the cast as it was`() = runTest {
        val (plans, db, _) = cast()
        val hit = plans.quoteAt("b", "f.epub", href, "She left. “", "Good morning")!!
        assertEquals(false, plans.thisIs("b", "f.epub", hit, characterId = null))
        assertNull(db.quotes.getValue(href).first { it.start == hit.start }.characterId)
        assertEquals(3, db.people.size)
        assertTrue(db.done.isNotEmpty())
    }
}
