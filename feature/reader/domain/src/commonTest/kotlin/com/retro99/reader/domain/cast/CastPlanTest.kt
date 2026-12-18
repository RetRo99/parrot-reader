package com.retro99.reader.domain.cast

import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastQuoteEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastPlanTest {
    private val pool = CastVoicePool(listOf("f1", "f2"), listOf("m1", "m2"), generic = "gen")
    private val chapter = CastText.paragraphs("It was late.\nElizabeth smiled. “Good evening, Mr. Darcy,” said Elizabeth, “I am glad.” He bowed.\n“Hmm,” said somebody.")

    @Test fun `a sentence is mapped by its letters however the reader spaced it`() {
        val spans = CastSentenceMapper.map(chapter, listOf("It was   late.", "Elizabeth smiled.", "missing sentence", "He bowed."))
        assertEquals("It was late.", chapter.substring(spans[0]!!.first, spans[0]!!.last + 1))
        assertNull(spans[2])
        assertEquals("He bowed.", chapter.substring(spans[3]!!.first, spans[3]!!.last + 1))
    }

    @Test fun `a sentence with narration and speech becomes pieces in two voices and plain narration is left alone`() {
        val quotes = CastQuoteFinder.find(chapter)
        val att = quotes.mapIndexed { i, _ -> if (i == 0 || i == 1) Attribution(1, 0.9, AttributionSource.Rules) else null }
        val sentences = listOf("It was late.", "Elizabeth smiled.", "“Good evening, Mr. Darcy,” said Elizabeth, “I am glad.”", "He bowed.", "“Hmm,” said somebody.")
        val plan = CastSentencePlanner.plan(chapter, sentences, quotes, att, "narr", pool, listOf(CastVoiceChoice(1, "f1", false)))
        assertNull(plan[0]); assertNull(plan[1]); assertNull(plan[3])
        assertEquals(listOf("f1", "narr", "f1"), plan[2]!!.map { it.voiceId })
        assertEquals("“Good evening, Mr. Darcy,”", plan[2]!![0].text)
        assertEquals(listOf("gen", "narr"), plan[4]!!.map { it.voiceId })
    }

    @Test fun `a sentence in the middle of a long quote reads in the speaker's voice`() {
        val text = CastText.paragraphs("“First. Second sentence here. Third one.” said Jane.")
        val quotes = CastQuoteFinder.find(text)
        val plan = CastSentencePlanner.plan(text, listOf("“First.", "Second sentence here.", "Third one.”", "said Jane."), quotes, listOf(Attribution(3, 0.9, AttributionSource.Rules)), "narr", pool, listOf(CastVoiceChoice(3, "f2", false)))
        assertEquals(listOf("f2"), plan[1]!!.map { it.voiceId })
        assertNull(plan[3])
    }

    @Test fun `the plan source gives null until the chapter is done and then the pieces`() = runTest {
        val book = FakeBook(listOf("OEBPS/c1.xhtml" to "It was late.\nElizabeth smiled.\n“Good evening,” said Elizabeth Bennet."))
        val db = FakeCastDatabase()
        val source = CastPlanSource(book, db)
        val sentences = listOf("It was late.", "Elizabeth smiled.", "“Good evening,” said Elizabeth Bennet.")
        assertNull(source.pieces("b", "f", "c1.xhtml", sentences, "narr", pool))
        db.saveCharacters("b", listOf(CastCharacterEntity(1, "Elizabeth Bennet", setOf("Elizabeth Bennet", "Elizabeth"), "Female", null, null, false)))
        val start = book.chapters[0].second.let { CastText.paragraphs(it) }.indexOf("“")
        db.saveChapter("b", "OEBPS/c1.xhtml", listOf(CastQuoteEntity(start, start + 15, 1, 0.9, "rules")), 1)
        val pieces = source.pieces("b", "f", "c1.xhtml", sentences, "narr", pool)!!
        assertEquals(listOf("narr"), pieces[2]!!.map { it.voiceId }.distinct().filter { it == "narr" })
        assertTrue(pieces[2]!!.first().voiceId in pool.female)
        assertTrue(source.isDone("b", "/OEBPS/c1.xhtml"))
    }

    @Test fun `a chapter where no speaker is known still reads its quotes in the dialogue voice`() = runTest {
        // Pride and Prejudice chapter 1: "said his lady", "returned she", no name beside any quote.
        val book = FakeBook(listOf("OEBPS/c1.xhtml" to "It was late.\n“Have you heard?” said his lady.\nHe had not."))
        val db = FakeCastDatabase()
        val source = CastPlanSource(book, db)
        val sentences = listOf("It was late.", "“Have you heard?” said his lady.", "He had not.")
        val start = CastText.paragraphs(book.chapters[0].second).indexOf("“")
        db.saveChapter("b", "OEBPS/c1.xhtml", listOf(CastQuoteEntity(start, start + 15, null, 0.0, "rules")), 1)
        val pieces = source.pieces("b", "f", "c1.xhtml", sentences, "narr", pool)
        assertEquals(listOf("gen", "narr"), pieces!![1]!!.map { it.voiceId })
        assertNull(pieces[0]); assertNull(pieces[2])
    }

    @Test fun `a locked voice wins over the default and the roster lists the busiest first`() = runTest {
        val db = FakeCastDatabase()
        db.saveCharacters("b", listOf(
            CastCharacterEntity(1, "Jane", setOf("Jane"), "Female", null, "f2", true),
            CastCharacterEntity(2, "Mr. Darcy", setOf("Mr. Darcy"), "Male", null, null, false),
        ))
        db.saveChapter("b", "c", listOf(CastQuoteEntity(0, 3, 2, 0.9, "rules"), CastQuoteEntity(5, 8, 2, 0.9, "rules"), CastQuoteEntity(9, 12, 1, 0.9, "rules")), 1)
        val roster = CastPlanSource(FakeBook(emptyList()), db).roster("b", pool)
        assertEquals(listOf(2L, 1L), roster.map { it.character.id })
        assertEquals("f2", roster[1].voiceId)
        assertTrue(roster[0].voiceId in pool.male)
    }

    @Test fun `chapter hrefs match with or without folders`() {
        assertTrue(CastHrefs.same("OEBPS/text/c1.xhtml", "text/c1.xhtml#p3"))
        assertTrue(!CastHrefs.same("OEBPS/c1.xhtml", "OEBPS/c11.xhtml"))
    }
}
