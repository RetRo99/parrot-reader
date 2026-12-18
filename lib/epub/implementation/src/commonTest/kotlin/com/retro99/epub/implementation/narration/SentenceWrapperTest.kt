package com.retro99.epub.implementation.narration

import kotlin.test.Test
import kotlin.test.assertEquals

/** Splits after . ! ? followed by a space; the space stays with the next piece. */
fun testSplit(text: String): List<IntRange> {
    val result = mutableListOf<IntRange>()
    var start = 0
    for (i in text.indices) {
        if (text[i] in ".!?" && (i + 1 == text.length || text[i + 1] == ' ')) {
            result += start..i
            start = i + 1
        }
    }
    if (start < text.length) result += start until text.length
    return result
}

class SentenceWrapperTest {

    private fun strip(xhtml: String) = xhtml.replace(Regex("""<span id="pa-\d+">"""), "").replace("</span>", "")

    private val page = """<?xml version="1.0"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Hi there. Again.</title><style>p { a: b. }</style></head>
<body><!-- A comment. Here. --><p class="x">One &amp; two. Three &lt;3 now!</p>
<p>He said <i>no</i>. Then left.</p><script>var a = "x. y.";</script><![CDATA[Raw one. Raw two.]]>
<nav><p>Skip me. Please.</p></nav><svg><text>Not me. Nor me.</text></svg><p>&#8212;</p><p>Caf&eacute; &nbsp;</p></body></html>"""

    @Test
    fun `a piece that is alone in its heading paragraph or line is marked as a block of its own`() {
        val wrapped = wrapSentences("<html><body><h2>I.</h2><p>Who did it? <i>I.</i> Then he left.</p><p>I.</p><h2>II.<br/>The Pool</h2></body></html>", 1, ::testSplit)
        assertEquals(listOf("I.", "Who did it?", "I.", "Then he left.", "I.", "II.", "The Pool"), wrapped.units.map { it.text })
        assertEquals(listOf(true, false, false, false, true, true, true), wrapped.units.map { it.ownBlock })
    }

    @Test
    fun `stripping the spans gives the input back`() {
        val wrapped = wrapSentences(page, 1, ::testSplit)
        assertEquals(page, strip(wrapped.xhtml))
    }

    @Test
    fun `text outside body and inside script style nav and svg is untouched`() {
        val wrapped = wrapSentences(page, 1, ::testSplit)
        assertEquals(
            listOf("One & two.", "Three <3 now!", "He said", "no", "Then left.", "Café"),
            wrapped.units.map { it.text },
        )
        assertEquals(false, wrapped.xhtml.contains("<title><span"))
    }

    @Test
    fun `entities stay raw inside the span and ids count from the first number`() {
        val wrapped = wrapSentences("<body><p>One &amp; two. Three &lt;3 now!</p></body>", 7, ::testSplit)
        assertEquals(
            "<body><p><span id=\"pa-7\">One &amp; two.</span> <span id=\"pa-8\">Three &lt;3 now!</span></p></body>",
            wrapped.xhtml,
        )
        assertEquals(listOf("pa-7", "pa-8"), wrapped.units.map { it.id })
        assertEquals(listOf("One & two.", "Three <3 now!"), wrapped.units.map { it.text })
    }

    @Test
    fun `a sentence across inline tags becomes one piece per text run`() {
        val wrapped = wrapSentences("<body><p>He said <i>no</i>. Then left.</p></body>", 1, ::testSplit)
        assertEquals(
            "<body><p><span id=\"pa-1\">He said</span> <i><span id=\"pa-2\">no</span></i>. <span id=\"pa-3\">Then left.</span></p></body>",
            wrapped.xhtml,
        )
    }

    @Test
    fun `punctuation only pieces are not wrapped`() {
        val wrapped = wrapSentences("<body><p>&#8212; ... 42</p></body>", 1) { listOf(0..1, 2..4, 5..7) }
        assertEquals(listOf("42"), wrapped.units.map { it.text })
    }

    @Test
    fun `an empty document gives no units`() {
        assertEquals(0, wrapSentences("<html><body/></html>", 1, ::testSplit).units.size)
    }
}
