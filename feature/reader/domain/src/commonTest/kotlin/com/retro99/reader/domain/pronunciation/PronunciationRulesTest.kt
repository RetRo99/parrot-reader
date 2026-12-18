package com.retro99.reader.domain.pronunciation

import kotlin.test.Test
import kotlin.test.assertEquals

class PronunciationRulesTest {
    private val hermione = PronunciationRule("Hermione", "her-MY-oh-nee")

    @Test
    fun `a whole word is replaced in any case`() {
        assertEquals("Said her-MY-oh-nee.", applyPronunciations("Said Hermione.", listOf(hermione)))
        assertEquals("her-MY-oh-nee and her-MY-oh-nee", applyPronunciations("HERMIONE and hermione", listOf(hermione)))
    }

    @Test
    fun `a possessive keeps its s`() {
        assertEquals("her-MY-oh-nee's wand", applyPronunciations("Hermione's wand", listOf(hermione)))
        assertEquals("her-MY-oh-nee’s wand", applyPronunciations("Hermione’s wand", listOf(hermione)))
        assertEquals("the Weasleys' house", applyPronunciations("the Weasleys' house", listOf(PronunciationRule("Weasley", "WEEZ-lee"))))
        assertEquals("the WEEZ-lees' house", applyPronunciations("the Weasleys' house", listOf(PronunciationRule("Weasleys", "WEEZ-lees"))))
    }

    @Test
    fun `no partial word is replaced`() {
        val don = PronunciationRule("Don", "dahn")
        assertEquals("Donut and Don't and Madon and O'Don", applyPronunciations("Donut and Don't and Madon and O'Don", listOf(don)))
        assertEquals("a dahn, dahn.", applyPronunciations("a Don, Don.", listOf(don)))
        assertEquals("Hermiones", applyPronunciations("Hermiones", listOf(hermione)))
    }

    @Test
    fun `a word next to a digit is not a whole word`() {
        assertEquals("Hermione2 3Hermione", applyPronunciations("Hermione2 3Hermione", listOf(hermione)))
    }

    @Test
    fun `the longer rule that starts first wins an overlap`() {
        val rules = listOf(PronunciationRule("Darcy", "DAR-see"), PronunciationRule("Mr. Darcy", "mister DAR-see"))
        assertEquals("mister DAR-see smiled", applyPronunciations("Mr. Darcy smiled", rules))
        assertEquals("then DAR-see smiled", applyPronunciations("then Darcy smiled", rules))
    }

    @Test
    fun `of two rules at one place the longer wins whatever the list order`() {
        val a = PronunciationRule("New York", "nyoo YORK")
        val b = PronunciationRule("New York City", "the big apple")
        assertEquals("the big apple", applyPronunciations("New York City", listOf(a, b)))
        assertEquals("the big apple", applyPronunciations("New York City", listOf(b, a)))
    }

    @Test
    fun `a respelling is not rewritten by another rule`() {
        val rules = listOf(PronunciationRule("Ron", "Hermione"), hermione)
        assertEquals("Hermione and her-MY-oh-nee", applyPronunciations("Ron and Hermione", rules))
    }

    @Test
    fun `nothing changes without rules or a match`() {
        assertEquals("Plain text", applyPronunciations("Plain text", emptyList()))
        assertEquals("Plain text", applyPronunciations("Plain text", listOf(hermione)))
        assertEquals("Plain text", applyPronunciations("Plain text", listOf(PronunciationRule(" ", "x"))))
    }
}
