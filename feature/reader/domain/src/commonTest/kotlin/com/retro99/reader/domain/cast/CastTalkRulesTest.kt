package com.retro99.reader.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Steps 2 to 4 of feat-cast-attr: "he said", untagged replies and "said the gentleman", voiced only when two signs agree. */
class CastTalkRulesTest {
    private val tags = CastTagRulesTest()
    private fun speakers(text: String) = tags.speakers(text)

    // cast-rules-push: two signs of one kind (who spoke two paragraphs back and two ahead) share their mistakes, 87 in 100: not sure enough to voice.
    @Test fun `a he replied with two signs of one kind is found but stays in the dialogue voice`() {
        val text = "\"Come in,\" said Mr. Bingley.\n\n\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said Elizabeth.\n\n\"It is,\" he replied.\n\n\"Indeed,\" said Elizabeth.\n\n\"Quite,\" said Mr. Darcy."
        assertEquals(listOf("Mr. Bingley", "Mr. Darcy", "Elizabeth", null, "Elizabeth", "Mr. Darcy"), speakers(text))
        val all = SpeechTagRules().scored(chapter(text))
        assertEquals("he:b2" to "Mr. Darcy", all.getValue(3).rule to tags.everyone.first { it.id == all.getValue(3).characterId }.name)
    }

    // two signs of two kinds (called by name just before, spoke two paragraphs back): 465 of 492 on the 20 novels, at worst 92.1
    @Test fun `a he replied with signs of two kinds is voiced`() {
        val text = "\"Come in,\" said Mr. Bingley.\n\n\"Good morning,\" said Mr. Darcy.\n\n\"Is it true, Mr. Darcy?\" said Elizabeth.\n\n\"It is,\" he replied."
        assertEquals(listOf("Mr. Bingley", "Mr. Darcy", "Elizabeth", "Mr. Darcy"), speakers(text))
        assertEquals("he:x2", SpeechTagRules().scored(chapter(text)).getValue(3).rule)
    }

    @Test fun `a he said with one sign only stays in the dialogue voice`() {
        assertEquals(listOf<String?>(null), speakers("The door opened for Mr. Darcy. \"Perhaps,\" he said."))
        assertEquals(listOf("Elizabeth", null), speakers("\"Is it true, Mr. Darcy?\" said Elizabeth.\n\n\"It is,\" he replied."))
    }

    @Test fun `a she said is never given to a man`() {
        val text = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true, Mr. Darcy?\" said Elizabeth.\n\n\"It is,\" she replied."
        assertEquals(listOf("Mr. Darcy", "Elizabeth", null), speakers(text))
    }

    @Test fun `an untagged reply between two lines of the same person is that person's`() {
        val text = "\"Will you come?\" said Jane.\n\n\"I will,\" said Elizabeth.\n\n\"When?\"\n\n\"Tomorrow,\" said Elizabeth.\n\n\"Good,\" said Jane."
        assertEquals(listOf("Jane", "Elizabeth", "Jane", "Elizabeth", "Jane"), speakers(text))
    }

    @Test fun `a quote that names a person is not that person's`() {
        val text = "\"Will you come?\" said Jane.\n\n\"I will,\" said Elizabeth.\n\n\"When, Jane?\"\n\n\"Tomorrow,\" said Elizabeth.\n\n\"Good,\" said Jane."
        assertEquals(listOf("Jane", "Elizabeth", null, "Elizabeth", "Jane"), speakers(text))
    }

    @Test fun `narration between two quotes ends the back and forth`() {
        val text = "\"Will you come?\" said Jane.\n\n\"I will,\" said Elizabeth.\n\nThe door opened and the room fell silent.\n\n\"When?\"\n\nNobody moved.\n\n\"Tomorrow,\" said Elizabeth.\n\n\"Good,\" said Jane."
        assertEquals(listOf("Jane", "Elizabeth", null, "Elizabeth", "Jane"), speakers(text))
    }

    // Round 2: "said the old woman" was learned as Rachael eleven times in Hard Times, from guesses that were each unsure.
    @Test fun `a description learned from unsure guesses is no surer than they are and is not voiced`() {
        val text = (0 until 11).joinToString("\n\n") { i ->
            when { i % 2 == 1 -> "\"Line $i,\" said Elizabeth."; i % 4 == 0 -> "\"Line $i,\" said Mr. Darcy."; else -> "\"Line $i,\" said the gentleman." }
        }
        assertEquals(List(11) { if (it % 2 == 1) "Elizabeth" else if (it % 4 == 0) "Mr. Darcy" else null }, speakers(text))
        val all = SpeechTagRules().scored(chapter(text))
        val darcy = tags.everyone.first { it.name == "Mr. Darcy" }.id
        for (i in listOf(2, 6, 10)) {
            assertEquals("desc" to darcy, all.getValue(i).rule to all.getValue(i).characterId)
            assertTrue(all.getValue(i).confidence < SpeechTagRules.MIN_CONFIDENCE, "quote $i: ${all.getValue(i).confidence}")
        }
    }

    // Round 2 review: the cap used the surest vote, so a pair of agreeing signs (0.65) lent its confidence to a description whose third vote had one sign only.
    @Test fun `a description is no surer than the weakest vote it needed`() {
        val text = (0 until 11).joinToString("\n\n") { i ->
            when { i % 2 == 1 -> "\"Line $i,\" said Elizabeth."; i % 4 == 0 -> "\"Line $i,\" said Mr. Darcy."; else -> "\"Line $i,\" said the gentleman." }
        }
        val all = SpeechTagRules().scored(chapter(text))
        for (i in listOf(2, 6, 10)) {
            assertEquals("desc", all.getValue(i).rule)
            assertTrue(all.getValue(i).confidence <= 0.5, "quote $i: ${all.getValue(i).confidence}")
        }
    }

    @Test fun `a description seen once is nobody`() {
        assertEquals(listOf("Elizabeth", null), speakers("\"Yes,\" said Elizabeth.\n\n\"No,\" said the gentleman, looking at Mr. Darcy."))
    }

    @Test fun `quoted words inside a sentence are not speech`() {
        assertEquals(listOf<String?>(null), speakers("Mr. Darcy said that Jane should be \"sent away,\" or left alone."))
    }

    @Test fun `every answer carries its rule and a confidence and the unsure ones are held back`() {
        val text = "\"Good morning,\" said Mr. Darcy.\n\n\"Is it true?\" said Elizabeth.\n\n\"It is,\" he replied.\n\nThe door opened for Mr. Bingley. \"Perhaps,\" he said."
        val chapter = chapter(text)
        val all = SpeechTagRules().scored(chapter)
        assertEquals(listOf("a-vs", "a-vs", "he:alt", "he:a2"), (0..3).map { all[it]?.rule })
        assertEquals(setOf(0, 1), SpeechTagRules().answers(chapter).keys)
        assertEquals(true, all.getValue(2).confidence < all.getValue(3).confidence && all.getValue(3).confidence < SpeechTagRules.MIN_CONFIDENCE)
        assertEquals(setOf(0, 1, 2, 3), SpeechTagRules(minConfidence = 0.5).answers(chapter).keys)
    }

    private fun chapter(text: String) = CastChapter(text, CastQuoteFinder.find(text), tags.everyone, CastMentionFinder.find(text, tags.everyone))
}
