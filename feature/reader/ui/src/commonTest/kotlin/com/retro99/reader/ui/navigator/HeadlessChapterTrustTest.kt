package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The parity gate found two shapes of chapter where the reader's own path produced no
 * sentence list at all, so the headless extractor's answer could not be trusted to match it
 * (see `docs/prepare-queue-plan.md` section 6). One of them is gone: the reader's splitter
 * no longer spins on a run of three or more full stops, and the two paths now agree on such
 * a chapter character for character, so it is prepared like any other.
 *
 * What is left is a chapter that is not well-formed XML — a named entity reference nothing
 * declares — which the WebView refuses to parse before any script runs. That is visible in
 * the chapter's own bytes before any audio is made, and such a chapter is dropped with a
 * reason rather than prepared into audio the reader could never play.
 */
class HeadlessChapterTrustTest {

    @Test fun `an ordinary chapter is trusted`() {
        assertTrue(headlessChapterTextIsTrustworthy("<html><body><p>One. Two.</p></body></html>"))
    }

    @Test fun `three full stops are trusted - now that the reader's script returns on them`() {
        // This was the gate's first mismatch. The script used to spin here; it now judges
        // the run at its last stop, which is what this port always did, so the two agree.
        assertTrue(headlessChapterTextIsTrustworthy("<html><body><p>She paused... Then left.</p></body></html>"))
    }

    @Test fun `four or more full stops are trusted too`() {
        assertTrue(headlessChapterTextIsTrustworthy("<p>Wait.... Then.</p>"))
        assertTrue(headlessChapterTextIsTrustworthy("<p>Wait..... Then.</p>"))
    }

    @Test fun `two full stops are fine - and so is one`() {
        // The script terminates on these; the parity run agreed on them character for character.
        assertTrue(headlessChapterTextIsTrustworthy("<p>Two dots.. still one sentence.</p>"))
        assertTrue(headlessChapterTextIsTrustworthy("<p>One dot. Then another.</p>"))
    }

    @Test fun `full stops separated by spaces are fine`() {
        // ". . ." is how most public-domain editions write an ellipsis, and it is not a run.
        assertTrue(headlessChapterTextIsTrustworthy("<p>She paused . . . then left.</p>"))
    }

    @Test fun `an undeclared named entity is not trusted`() {
        assertFalse(headlessChapterTextIsTrustworthy("<p>Caf&eacute;&nbsp;noir.</p>"))
        assertFalse(headlessChapterTextIsTrustworthy("<p>A &mdash; dash.</p>"))
    }

    @Test fun `the five entities XML declares itself are trusted`() {
        assertTrue(
            headlessChapterTextIsTrustworthy(
                "<p>Salt &amp; pepper, &lt;here&gt;, &quot;quoted&quot;, it&apos;s fine.</p>",
            ),
        )
    }

    @Test fun `numeric references are trusted - in either notation`() {
        assertTrue(headlessChapterTextIsTrustworthy("<p>Caf&#233;&#160;noir, 2 &#x2014; 3.</p>"))
    }

    @Test fun `a named entity the document declares itself is trusted`() {
        // A DOCTYPE with an internal subset really does define it, so the WebView parses it.
        assertTrue(
            headlessChapterTextIsTrustworthy(
                """
                <!DOCTYPE html [<!ENTITY nbsp "&#160;">]>
                <html><body><p>100&nbsp;g.</p></body></html>
                """.trimIndent(),
            ),
        )
    }

    @Test fun `the HTML names the reader is served as numbers are trusted - and read the same`() {
        val raw = "<p>Caf&eacute;&nbsp;noir &mdash; &amp; more&hellip;</p>"
        val served = numericHtmlEntities(raw)

        assertEquals("<p>Caf&#233;&#160;noir &#8212; &amp; more&#8230;</p>", served)
        assertTrue(headlessChapterTextIsTrustworthy(served))
        assertEquals(decodeEntities(raw), decodeEntities(served))
    }

    @Test fun `a name that is not HTML either stays as written and is still refused`() {
        val served = numericHtmlEntities("<p>A &madeup; name.</p>")

        assertEquals("<p>A &madeup; name.</p>", served)
        assertFalse(headlessChapterTextIsTrustworthy(served))
    }

    @Test fun `a name the document declares itself is left to its declaration`() {
        val xhtml = """<!DOCTYPE html [<!ENTITY nbsp "&#32;">]><p>A&nbsp;b</p>"""

        assertEquals(xhtml, numericHtmlEntities(xhtml))
    }

    @Test fun `a bare ampersand is not an entity reference and does not condemn a chapter`() {
        assertTrue(headlessChapterTextIsTrustworthy("<p>Salt & pepper, loose in the text.</p>"))
    }

    @Test fun `a pre-tagged chapter is trusted - dots and all`() {
        // A media-overlay book ships its own sentence spans, so the reader skips
        // buildSentenceSpans altogether. Trusted before the fix and after it.
        assertTrue(
            headlessChapterTextIsTrustworthy(
                """<p><span id="c1.xhtml-sentence1">She paused... Then left.</span></p>""",
            ),
        )
        assertTrue(
            headlessChapterTextIsTrustworthy(
                """<p><span class="parrot-sentence" id="s1">Wait.... Then.</span></p>""",
            ),
        )
    }

    @Test fun `a pre-tagged chapter is not trusted if the WebView cannot parse it`() {
        // Pre-tagged spans do not help with a document that is not well-formed XML: the
        // parse fails before any script runs.
        assertFalse(
            headlessChapterTextIsTrustworthy(
                """<p><span id="c1.xhtml-sentence1">Caf&eacute; noir.</span></p>""",
            ),
        )
    }

    @Test fun `why a chapter is not trusted is said - so the drop has a reason`() {
        assertEquals(
            HeadlessChapterTrust.TRUSTED,
            headlessChapterTrust("<p>One. Two.</p>"),
        )
        assertEquals(
            HeadlessChapterTrust.TRUSTED,
            headlessChapterTrust("<p>She paused... Then left.</p>"),
        )
        assertEquals(
            HeadlessChapterTrust.READER_CANNOT_PARSE,
            headlessChapterTrust("<p>Caf&eacute; noir.</p>"),
        )
    }

    @Test fun `an ellipsis does not excuse a document the WebView cannot parse`() {
        // The ellipsis is no longer a reason to refuse anything, but the undeclared entity
        // still is, and it is still the whole reason there are no sentences.
        assertEquals(
            HeadlessChapterTrust.READER_CANNOT_PARSE,
            headlessChapterTrust("<p>Caf&eacute; noir... Then more.</p>"),
        )
    }
}
