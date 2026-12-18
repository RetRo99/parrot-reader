package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Narration's sentence counts on a page only in the page's own document: ids restart per document. */
class NarrationSentenceInTest {

    private fun at(href: String, sentence: String? = null) = LocatorState(
        href = href, type = "", title = null, progression = null, position = null, totalProgression = null,
        fragments = sentence?.let { listOf(it) },
    )

    @Test
    fun `narration's sentence counts on a page of its own document`() {
        assertEquals("s3", narrationSentenceIn(at("OEBPS/ch1.xhtml"), at("/OEBPS/ch1.xhtml#s3", "s3")))
    }

    @Test
    fun `a hand turn into another chapter with the same sentence id is not narration's page`() {
        assertNull(narrationSentenceIn(at("OEBPS/ch2.xhtml"), at("OEBPS/ch1.xhtml", "s3")))
    }

    @Test
    fun `after an End of ch pause the finished chapter's last sentence does not count in the next`() {
        assertNull(narrationSentenceIn(at("OEBPS/ch2.xhtml"), at("OEBPS/ch1.xhtml", "s40")))
    }

    @Test
    fun `no narration yet counts nowhere`() {
        assertNull(narrationSentenceIn(at("OEBPS/ch1.xhtml"), null))
    }
}
