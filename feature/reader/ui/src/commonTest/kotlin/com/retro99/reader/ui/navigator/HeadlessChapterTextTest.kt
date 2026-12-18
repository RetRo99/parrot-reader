package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsSentenceChunker
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The headless chapter-text extractor: a chapter's sentence texts from its XHTML, with no
 * reader on screen and no WebView.
 *
 * Every expectation here is what the reader's own pipeline produces for the same bytes, as
 * far as that can be worked out without a DOM: the text nodes a `TreeWalker` with
 * `SHOW_TEXT` would visit, grouped by their nearest block ancestor, split by the reader's
 * own splitter, whitespace-collapsed and chunked. The DOM half of the parity gate cannot be
 * run in a host test — JavaScript in a WebView against a laid-out page — so these tests say
 * what this code means to do, and `tools/parity/parity_check.py` on a device says whether
 * the reader agrees.
 *
 * The quirks below are reproduced on purpose, not tidied up. Each one is a place where a
 * "correct" extractor would differ by a character and so make every prepared sentence of
 * the chapter unfindable.
 */
class HeadlessChapterTextTest {

    private fun sentences(body: String, head: String = "") = headlessChapterSentenceTexts(
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE html>
        <html xmlns="http://www.w3.org/1999/xhtml">
        <head><title>Not read aloud</title>$head</head>
        <body>$body</body>
        </html>
        """.trimIndent(),
    )

    @Test fun `a paragraph is its sentences`() {
        assertEquals(
            listOf("One sentence.", "And a second one."),
            sentences("<p>One sentence. And a second one.</p>"),
        )
    }

    @Test fun `each block is its own group - so a heading never joins the paragraph under it`() {
        assertEquals(
            listOf("Chapter 1", "It was a dark night."),
            sentences("<h1>Chapter 1</h1>\n<p>It was a dark night.</p>"),
        )
    }

    @Test fun `nested inline markup is one run of text - not three`() {
        assertEquals(
            listOf("Hello world."),
            sentences("<p>Hello <em>world</em>.</p>"),
        )
    }

    @Test fun `a lone space between two inline elements survives - because the Range takes it`() {
        // The two halves of the reader's pipeline work on different text, and the parity
        // run on a device is what said so. The walker rejects a whitespace-only node, so
        // the *offsets* are found in "a bc"; the sentence's *text* is then read off a DOM
        // Range over those offsets, and extractContents takes everything between its
        // boundaries — the rejected space included. So the reader says "a b c".
        assertEquals(
            listOf("a b c"),
            sentences("<p>a <em>b</em> <em>c</em></p>"),
        )
    }

    @Test fun `a non-breaking space becomes an ordinary space`() {
        // JavaScript's \s includes U+00A0 and Java's does not, so collapsing with the
        // platform's own whitespace class would leave it in place and change the key.
        assertEquals(
            listOf("Café noir.", "Café clair."),
            sentences("<p>Caf&eacute;&nbsp;noir. Caf&#233; clair.</p>"),
        )
    }

    @Test fun `the XML entities - the named ones and numeric references are all decoded`() {
        assertEquals(
            listOf("Salt & pepper, <here>, \"quoted\", it's 2 × 3, — end."),
            sentences(
                "<p>Salt &amp; pepper, &lt;here&gt;, &quot;quoted&quot;, it&apos;s " +
                    "2 &#215; 3, &#x2014; end.</p>",
            ),
        )
    }

    @Test fun `a list is one sentence group per item`() {
        assertEquals(
            listOf("Salt.", "Pepper.", "Thyme."),
            sentences("<ul>\n  <li>Salt.</li>\n  <li>Pepper.</li>\n  <li>Thyme.</li>\n</ul>"),
        )
    }

    @Test fun `a table is one group per cell - headers included`() {
        assertEquals(
            listOf("Spice", "Weight", "Salt.", "20 g."),
            sentences(
                """
                <table>
                  <tr><th>Spice</th><th>Weight</th></tr>
                  <tr><td>Salt.</td><td>20 g.</td></tr>
                </table>
                """.trimIndent(),
            ),
        )
    }

    @Test fun `a footnote marker is glued to the sentence it sits in`() {
        // Which is what the reader says too: the marker is a text node inside the block.
        assertEquals(
            listOf("The stock simmers1 for an hour."),
            sentences("""<p>The stock simmers<a href="#fn1" id="r1"><sup>1</sup></a> for an hour.</p>"""),
        )
    }

    @Test fun `Japanese sentences end at the ideographic full stop - with no space`() {
        assertEquals(
            listOf("これは文です。", "これも文です。"),
            sentences("<p>これは文です。これも文です。</p>"),
        )
    }

    @Test fun `an image's alt text is not read - because it is not in the text`() {
        assertEquals(
            listOf("Caption here."),
            sentences("""<p><img src="a.png" alt="A cat on a windowsill."/> Caption here.</p>"""),
        )
    }

    @Test fun `a chapter with no text has no sentences`() {
        assertEquals(emptyList(), sentences("""<img src="a.png" alt="Only a picture."/>"""))
        assertEquals(emptyList(), sentences(""))
        assertEquals(emptyList(), sentences("   \n\t  "))
    }

    @Test fun `a one-page section is still a chapter`() {
        assertEquals(
            listOf("A Note", "That is all there is."),
            sentences("<section><h1>A Note</h1><p>That is all there is.</p></section>"),
        )
    }

    @Test fun `script and style are not text`() {
        assertEquals(
            listOf("Only this."),
            sentences(
                "<script>var x = 'Not this.';</script>" +
                    "<style>p { content: 'Nor this.'; }</style>" +
                    "<p>Only this.</p>",
            ),
        )
    }

    @Test fun `the head's title is not a sentence of the chapter`() {
        // The reader walks document.body, so nothing above it is ever read aloud.
        assertEquals(listOf("The body."), sentences("<p>The body.</p>"))
    }

    @Test fun `a comment is not text`() {
        assertEquals(
            listOf("Kept."),
            sentences("<p><!-- Dropped. -->Kept.</p>"),
        )
    }

    @Test fun `text that leaves a block and comes back is three groups`() {
        // The grouping is by *consecutive* nearest block, so the paragraph splits the div's
        // own text in two rather than joining it up.
        assertEquals(
            listOf("Before", "Inside.", "after"),
            sentences("<div>Before<p>Inside.</p>after</div>"),
        )
    }

    @Test fun `loose text in the body is a group of its own`() {
        assertEquals(listOf("Loose text."), sentences("Loose text."))
    }

    @Test fun `a long sentence is chunked exactly as the reader chunks it`() {
        // Both paths hand the sentence to the same Kotlin TtsSentenceChunker, so what has
        // to be proven is only that the headless path really goes through it — including
        // its own off-by-one, which lets a chunk end one character past the 280 limit.
        val long = "word, ".repeat(60) + "end."
        val chunks = sentences("<p>$long</p>")
        assertEquals(TtsSentenceChunker.chunk(long), chunks)
        assertEquals(true, chunks.size > 1, "a 364-character sentence is more than one chunk")
    }

    @Test fun `a chapter that already carries sentence elements is read from them`() {
        // Media-overlay books ship per-sentence ids; the reader uses those rather than
        // building its own, and so does this.
        assertEquals(
            listOf("First one.", "Second one."),
            sentences(
                """<p><span id="c1.xhtml-sentence1">First one.</span> """ +
                    """<span id="c1.xhtml-sentence2">Second one.</span></p>""",
            ),
        )
    }

    @Test fun `a pre-tagged chapter reads only the tagged text - and nothing between`() {
        assertEquals(
            listOf("Tagged."),
            sentences("""<p><span class="parrot-sentence" id="s1">Tagged.</span> Untagged.</p>"""),
        )
    }

    @Test fun `a line break is not a block - so the two lines are one run of text`() {
        // And so a full stop with no space after it is not a sentence end: the reader says
        // one sentence here, and a tidier extractor saying two would change every key.
        assertEquals(
            listOf("One line.Another line."),
            sentences("<p>One line.<br/>Another line.</p>"),
        )
    }
}

/** The keeper's sentences carry the ids the reader's page gives them (RA-11, RA-31). */
class HeadlessChapterSentencesTest {

    private fun chapter(body: String) =
        """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head><body>$body</body></html>"""

    @Test fun `the pieces of a long sentence share one page id and the next sentence gets the next id`() {
        val long = (1..60).joinToString(" ") { "word$it" } + ", " + (1..30).joinToString(" ") { "more$it" } + "."
        val sentences = headlessChapterSentences(chapter("<p>$long Next.</p>"))

        val ids = sentences.map { it.elementId }.distinct()
        assertEquals(listOf("parrot-sentence-0", "parrot-sentence-1"), ids)
        assertEquals("Next.", sentences.last().text)
        assertEquals(sentences.indices.toList(), sentences.map { it.index })
    }
}
