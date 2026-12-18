package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SentenceVisibilityCheckerTest {

    @Test
    fun `a sentence missing from the page does not turn the page`() {
        // When
        val result = SentenceVisibilityChecker.parseVisibilityResult(
            json = """{"status":"not_found"}""",
            elementId = "parrot-sentence-5",
        )

        // Then
        assertFalse(result.needsPageTurn)
    }

    @Test
    fun `scroll mode - a sentence scrolled off the screen is not on the page`() {
        // Every line is inside the width (no columns), all of them above or below the screen.
        val result = SentenceVisibilityChecker.parseVisibilityResult(
            json = """{"status":"found","totalLines":3,"linesOffScreen":0,"linesOffVertically":3,"firstCharOffset":10.0,"vw":400.0}""",
            elementId = "parrot-sentence-5",
        )

        assertEquals(0.0, result.visibleFraction)
        assertFalse(result.showsOnPage)
        assertTrue("linesOffVertically" in SentenceVisibilityChecker.getVisibilityCheckScript("parrot-sentence-5"), "the page script reports it")
    }

    @Test
    fun `a sentence on the next page still turns the page`() {
        // When
        val result = SentenceVisibilityChecker.parseVisibilityResult(
            json = """{"status":"found","totalLines":2,"linesOffScreen":2,"firstCharOffset":10.0,"vw":400.0}""",
            elementId = "parrot-sentence-5",
        )

        // Then
        assertTrue(result.needsPageTurn)
        assertEquals(0.0, result.visibleFraction)
    }

    @Test
    fun `RA-50 a missing element is not reported as on the page`() {
        val result = SentenceVisibilityChecker.parseVisibilityResult("""{"status":"not_found"}""", "iv")
        assertFalse(result.isKnown)
        assertFalse(result.showsOnPage)
        assertFalse(result.needsPageTurn, "read aloud's page turning still sees fully visible")
        assertEquals(1.0, result.visibleFraction)
    }

    @Test
    fun `RA-50 an answer without geometry is not reported as on the page`() {
        val result = SentenceVisibilityChecker.parseVisibilityResult("""{"status":"found","totalLines":1}""", "iv")
        assertFalse(result.showsOnPage)
    }

    @Test
    fun `RA-50 an element on the page is reported as on the page`() {
        val result = SentenceVisibilityChecker.parseVisibilityResult(
            """{"status":"found","totalLines":1,"linesOffScreen":0,"firstCharOffset":0.0,"vw":400.0}""",
            "iv",
        )
        assertTrue(result.isKnown)
        assertTrue(result.showsOnPage)
    }

    @Test
    fun `RA-50 a book anchor id is escaped in the page script`() {
        val script = SentenceVisibilityChecker.getVisibilityCheckScript("it's\\x")
        assertTrue("getElementById('it\\'s\\\\x')" in script, script.lines().first { "getElementById" in it })
    }
}
