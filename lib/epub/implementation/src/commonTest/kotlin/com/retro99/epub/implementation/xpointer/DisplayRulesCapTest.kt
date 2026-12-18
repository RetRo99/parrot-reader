package com.retro99.epub.implementation.xpointer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0351: a huge or hostile style sheet must not make every chapter build slow. */
class DisplayRulesCapTest {
    private fun element(cls: String) = RawElement("span", null, mapOf("class" to cls))

    @Test
    fun `rules past the cap are ignored and the first ones still apply`() {
        val sheet = (0 until 20_000).joinToString("\n") { ".c$it { display: block }" }

        val rules = DisplayRules.of(listOf(sheet))

        assertEquals(true, rules.blockOf(element("c0")))
        assertEquals(true, rules.blockOf(element("c1999")))
        assertNull(rules.blockOf(element("c19999")), "a rule past the cap does not apply")
    }

    @Test
    fun `text past the size cap of one sheet is not read`() {
        val sheet = ".early { display: block }\n" + "/* ${"x".repeat(2_000_000)} */\n" + ".late { display: block }"

        val rules = DisplayRules.of(listOf(sheet))

        assertEquals(true, rules.blockOf(element("early")))
        assertNull(rules.blockOf(element("late")))
    }

    @Test
    fun `many sheets are read only up to a total budget`() {
        val sheets = (0 until 10).map { ".s$it { display: block }\n/* ${"x".repeat(900_000)} */" }

        val rules = DisplayRules.of(sheets)

        assertEquals(true, rules.blockOf(element("s0")))
        assertNull(rules.blockOf(element("s9")), "a sheet past the total budget is not read")
    }
}
