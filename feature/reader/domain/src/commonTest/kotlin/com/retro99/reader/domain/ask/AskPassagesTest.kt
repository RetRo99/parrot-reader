package com.retro99.reader.domain.ask

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AskPassagesTest {
    private fun passage(text: String, start: Int = 0) = AskPassage(start, start + text.length, text)

    @Test
    fun `paragraphs end before the bound and the last one is cut at it`() {
        val text = "First paragraph that is long enough to stand alone, with plenty of words in it to pass the minimum length of a passage, and then a few more words besides.\nSecond paragraph that is also long enough to stand alone, again with plenty of words in it, all the way through."
        val bound = text.indexOf("Second") + 20
        val passages = passagesBefore(text, bound)
        assertEquals(2, passages.size)
        assertTrue(passages.all { it.end <= bound })
        assertEquals("Second paragraph tha", passages.last().text)
        assertEquals(emptyList(), passagesBefore(text, 0))
    }

    @Test
    fun `short lines are joined with the next one and long paragraphs are split at a sentence`() {
        val lines = "\"Yes.\"\n\"No.\"\n" + "A longer line that closes the little exchange of the two people, long enough now to be a passage by itself."
        assertEquals(1, passagesBefore(lines, lines.length).size)
        val long = (1..60).joinToString(" ") { "Sentence number $it ends here." }
        val pieces = passagesBefore(long, long.length)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.text.length <= 1_200 && it.text.endsWith(".") })
        assertEquals(long.length, pieces.last().end)
    }

    @Test
    fun `a rare name outweighs common words`() {
        val passages = listOf(
            passage("The weather was fine and the road was long and the day was warm for the time of year.", 0),
            passage("Wickham walked in the garden with the colonel and spoke of a debt.", 100),
            passage("The road to the village was long, and the weather turned cold for the day.", 200),
        )
        assertEquals(passages[1], rankPassages("Who is Wickham?", passages).first())
        assertEquals(listOf(passages[1]), rankPassages("Who is Wickham?", passages))
    }

    @Test
    fun `stop words alone find nothing and ties go to the later passage`() {
        val passages = listOf(passage("Lydia danced all night.", 0), passage("Lydia sang all day.", 50))
        assertEquals(emptyList(), rankPassages("what is the", passages))
        assertEquals(emptyList(), rankPassages("", passages))
        val tied = listOf(passage("Lydia danced.", 0), passage("Lydia danced.", 50))
        assertEquals(50, rankPassages("Lydia", tied).first().start)
    }

    @Test
    fun `a passage with more of the question's words ranks higher`() {
        val both = passage("Darcy refused to dance with Elizabeth at the ball.", 0)
        val one = passage("Darcy rode out to Pemberley that morning in the rain.", 100)
        assertEquals(both, rankPassages("Why did Darcy refuse to dance with Elizabeth", listOf(one, both)).first())
    }

    @Test
    fun `the budget is never exceeded and the kept passages are back in reading order`() {
        val a = passage("a".repeat(400), 0)
        val b = passage("b".repeat(400), 1000)
        val c = passage("c".repeat(40), 2000)
        val kept = withinBudget(listOf(b, a, c), 110)
        assertEquals(listOf(b, c).sortedBy { it.start }, kept)
        assertTrue(kept.sumOf { estimateTokens(it.text.length) } <= 110)
        assertEquals(emptyList(), withinBudget(listOf(a), 10))
        assertEquals(emptyList(), withinBudget(listOf(a), 0))
    }

    @Test
    fun `terms drop stop words and one letter words`() {
        assertEquals(listOf("darcy", "pemberley"), askTerms("Who is Darcy, at Pemberley? I a"))
    }
}
