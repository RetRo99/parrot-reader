package com.retro99.reader.domain.ask

import com.retro99.reader.domain.xray.XRayIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AskContextTest {
    private val clock = "The old clock struck midnight."
    private val before = "the road ahead."

    /** Chapter three: the clock strikes twice, and the second time a secret follows. */
    private val chapterThree = listOf(
        "The carriage rolled on through the rain. The coachman said nothing about $before",
        "$clock Elizabeth held her breath and watched the window.",
        "Nothing stirred in the lane for a long while, and she thought of Darcy and of $before",
        "$clock ZEBRAUNSEEN the butler was the murderer, and he had hidden the letter in the cellar.",
        "The ending of the whole book is that ZEBRAUNSEEN confessed.",
    ).joinToString("\n")

    private val files = listOf(
        "ch1.xhtml" to "Elizabeth Bennet lived at Longbourn with her sisters. Mr. Darcy came to Netherfield in the autumn.\nElizabeth thought Darcy proud, and said so to Charlotte.",
        "ch2.xhtml" to "Charlotte Lucas called at Longbourn. Elizabeth told Charlotte about Darcy and the ball at Netherfield.\nDarcy had refused to dance with Elizabeth.",
        "ch3.xhtml" to chapterThree,
    )
    private val index = XRayIndex.build(files)

    private fun bound(progression: Double? = 0.1, quote: String = clock, ahead: String = before) = index.boundFor("ch3.xhtml", progression, quote, ahead)!!

    /** Every word of the prompt that is book text must come from before the bound. */
    private fun assertNoneAfter(plan: AskRequestPlan, bound: Int) {
        val prompt = plan.messages.joinToString("\n") { it.content }
        val after = index.text.substring(bound)
        after.split('\n').map { it.trim() }.filter { it.length > 20 }.forEach { line -> assertFalse(line in prompt, "text after the position is in the prompt: $line") }
        assertFalse("ZEBRAUNSEEN" in prompt && "ZEBRAUNSEEN" !in plan.messages.last().content.substringAfter("Question:"), "the secret leaked")
        plan.sources.forEach { assertTrue(it.offset + it.excerpt.length <= bound, "source $it ends after the bound $bound") }
    }

    @Test
    fun `a repeated phrase picks the first place and nothing after it is sent`() {
        val bound = bound()
        assertEquals(index.text.indexOf(clock), bound)
        val plan = buildAskContext(index, bound, "Who is ZEBRAUNSEEN and where is the letter?")
        assertNoneAfter(plan, bound)
        assertFalse("murderer" in plan.messages.joinToString { it.content })
    }

    @Test
    fun `an image heavy chapter whose progression runs far ahead still sends nothing after the words`() {
        // The page reports 95 percent because pictures fill the layout; the words say the reader is at the first clock.
        val bound = bound(progression = 0.95)
        assertEquals(index.text.indexOf(clock), bound)
        assertNoneAfter(buildAskContext(index, bound, "Who is ZEBRAUNSEEN?"), bound)
    }

    @Test
    fun `words that cannot be found leave only the earlier chapters`() {
        val bound = index.boundFor("ch3.xhtml", 0.9, "words not in the chapter", "nor these")!!
        assertEquals(index.chapters[2].start, bound)
        val plan = buildAskContext(index, bound, "Who is ZEBRAUNSEEN? What happened with the clock?")
        assertNoneAfter(plan, bound)
        assertFalse("clock" in plan.messages.last().content.substringBefore("Question:"))
    }

    @Test
    fun `the current chapter is sent up to the position and not past it`() {
        val bound = index.text.indexOf("Nothing stirred")
        val plan = buildAskContext(index, bound, "What did the coachman say?")
        val user = plan.messages.last().content
        assertTrue("The chapter the reader is in" in user)
        assertTrue("Elizabeth held her breath" in user)
        assertFalse("Nothing stirred" in user)
        assertNoneAfter(plan, bound)
    }

    @Test
    fun `earlier passages are numbered and the answer's numbers find them`() {
        val bound = bound()
        val plan = buildAskContext(index, bound, "Why did Darcy refuse to dance with Elizabeth?")
        assertTrue(plan.sources.isNotEmpty())
        assertEquals(plan.sources.indices.map { it + 1 }, plan.sources.map { it.id })
        val darcy = plan.sources.first { "refused to dance" in it.excerpt }
        assertEquals("ch2.xhtml", darcy.href)
        assertTrue("[${darcy.id}]" in plan.messages.last().content)
        assertEquals(listOf(darcy), citedSources("He refused [${darcy.id}] and said so [9].", plan.sources))
        assertEquals(plan.sources.map { it.offset }, plan.sources.map { it.offset }.sorted())
    }

    @Test
    fun `names seen so far and earlier turns are included and the system prompt forbids outside knowledge`() {
        val plan = buildAskContext(index, bound(), "And then?", history = listOf(AskTurn(true, "Who is Darcy?"), AskTurn(false, "A proud gentleman [1].")), names = listOf("Elizabeth Bennet", "Darcy"))
        assertEquals(listOf("system", "user", "assistant", "user"), plan.messages.map { it.role })
        assertTrue("Names that have appeared so far: Elizabeth Bennet, Darcy" in plan.messages.last().content)
        val system = plan.messages.first().content
        assertTrue(ASK_UNKNOWN_ANSWER in system)
        assertTrue("Do not use anything you know about this book" in system)
        assertTrue(plan.messages.last().content.endsWith("Question: And then?"))
    }

    @Test
    fun `only the last four turns are kept`() {
        val history = (1..10).map { AskTurn(it % 2 == 1, "turn $it") }
        val plan = buildAskContext(index, bound(), "next", history = history)
        assertEquals(listOf("turn 7", "turn 8", "turn 9", "turn 10"), plan.messages.drop(1).dropLast(1).map { it.content })
    }

    @Test
    fun `a book with nothing read yet says so`() {
        val first = XRayIndex.build(listOf("a.xhtml" to "Opening line of the first chapter."))
        val plan = buildAskContext(first, 0, "Who is she?")
        assertTrue("has not read any text yet" in plan.messages.last().content)
        assertTrue(plan.sources.isEmpty())
    }

    @Test
    fun `the request stays inside the token budget for a huge book at several budgets`() {
        val paragraph = "Elizabeth and Darcy spoke of Netherfield and the winter ball at length, as people do. ".repeat(4)
        val big = XRayIndex.build((1..120).map { "c$it.xhtml" to (1..40).joinToString("\n") { n -> "$paragraph Marker$it$n." } })
        val bound = big.chapters[100].start + 5_000
        for (budget in listOf(1_000, 3_000, ASK_DEFAULT_BUDGET_TOKENS)) {
            val plan = buildAskContext(big, bound, "What did Elizabeth say to Darcy about the ball at Netherfield?", names = listOf("Elizabeth", "Darcy"), budgetTokens = budget)
            val tokens = estimateTokens(plan.messages.sumOf { it.content.length })
            assertTrue(tokens <= budget, "budget $budget but the request is about $tokens tokens")
            assertTrue(plan.sources.all { it.offset + it.excerpt.length <= bound })
        }
    }

    @Test
    fun `citations are found stripped and held back while half streamed`() {
        assertEquals(listOf(2, 1, 3), citedIds("He left [2], [1, 3] and [2] again."))
        assertEquals("He left, and again.", withoutCitations("He left [2], [1, 3] and [2] again."))
        assertEquals("She went home", withoutCitations("She went home [1"))
        assertEquals("[sic] stays", withoutCitations("[sic] stays"))
        assertTrue(isUnknownAnswer("The book hasn't told you that yet."))
        assertTrue(isUnknownAnswer("\"The book hasn't told you that yet\""))
        assertFalse(isUnknownAnswer("Darcy proposed."))
    }
}
