package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.KoXPointer
import com.retro99.epub.api.ParrotToXPointerRung
import com.retro99.epub.api.TextQuote
import com.retro99.epub.api.XPointerRung
import com.retro99.epub.api.parseKoXPointer
import com.retro99.epub.implementation.EpubPackage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun engineFor(book: FixtureBook): XPointerEngine {
    val spine = EpubPackage.parse(book.files.getValue("OEBPS/content.opf"), "OEBPS/content.opf").spine.map { it.path }
    return XPointerEngine(spine) { href -> book.files[href] }
}

internal fun page(body: String): String =
    """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>T</title></head><body>$body</body></html>"""

private fun engineOf(vararg chapters: String): XPointerEngine {
    val files = chapters.mapIndexed { index, body -> "c${index + 1}.xhtml" to page(body) }.toMap()
    return XPointerEngine(files.keys.toList()) { href -> files[href] }
}

class XPointerEngineTest {

    @Test
    fun `every fixture pointer pulls to the character count the fixture holds`() = runTest {
        kosyncFixtureBooks.forEach { book ->
            val engine = engineFor(book)
            book.targets.forEach { target ->
                listOf(target.xpointer, target.explicitForm).forEach { pointer ->
                    val result = engine.toParrot(pointer, null)

                    val place = assertNotNull(result.place, pointer)
                    assertEquals(XPointerRung.Full, result.rung, pointer)
                    assertEquals("OEBPS/${target.href}", place.href, pointer)
                    assertEquals(target.charsBefore.toDouble() / target.charsTotal, place.progression, 1e-9, pointer)
                }
            }
        }
    }

    @Test
    fun `the quote starts with the fixture's text at the place`() = runTest {
        kosyncFixtureBooks.forEach { book ->
            val engine = engineFor(book)
            book.targets.forEach { target ->
                val quote = assertNotNull(engine.toParrot(target.xpointer, null).place?.quote, target.xpointer)
                val expected = target.quote.substringAfter('|')
                val shared = minOf(quote.highlight.length, expected.length)

                assertTrue(shared >= minOf(16, expected.length), "${target.location}: '${quote.highlight}'")
                assertEquals(expected.take(shared), quote.highlight.take(shared), target.location)
            }
        }
    }

    @Test
    fun `every fixture place pushes back to the pointer it came from by quote and by progression`() = runTest {
        kosyncFixtureBooks.forEach { book ->
            val engine = engineFor(book)
            book.targets.forEach { target ->
                val place = assertNotNull(engine.toParrot(target.xpointer, null).place)

                val byQuote = assertNotNull(engine.fromParrot(place.href, place.progression, place.quote), target.location)
                val byShare = assertNotNull(engine.fromParrot(place.href, place.progression, null), target.location)

                assertEquals(target.xpointer, byQuote.xpointer.toString(), target.location)
                assertEquals(ParrotToXPointerRung.Quote, byQuote.rung, target.location)
                assertEquals(target.xpointer, byShare.xpointer.toString(), target.location)
                assertEquals(ParrotToXPointerRung.Progression, byShare.rung, target.location)
            }
        }
    }

    @Test
    fun `every page top KOReader pushed resolves in full and survives the round trip`() = runTest {
        kosyncFixtureBooks.forEach { book ->
            val engine = engineFor(book)
            book.pageTops.forEach { (pointer, _) ->
                val first = engine.toParrot(pointer, null)
                val place = assertNotNull(first.place, pointer)
                assertEquals(XPointerRung.Full, first.rung, pointer)

                val back = assertNotNull(engine.fromParrot(place.href, place.progression, place.quote), pointer)
                val second = assertNotNull(engine.toParrot(back.xpointer.toString(), null).place, pointer)

                assertEquals(place.progression, second.progression, 1e-12, "$pointer -> ${back.xpointer}")
            }
        }
    }

    @Test
    fun `every probe real KOReader answered agrees with the converter`() {
        var checked = 0
        var valid = 0
        kosyncFixtureBooks.filter { it.probes.isNotEmpty() }.forEach { book ->
            val href = { fragment: Int? ->
                val spine = EpubPackage.parse(book.files.getValue("OEBPS/content.opf"), "OEBPS/content.opf").spine.map { it.path }
                spine[(fragment ?: 1) - 1]
            }
            val doms = HashMap<String, ChapterDom>()
            book.probes.forEach { probe ->
                val pointer = assertNotNull(parseKoXPointer(probe.xpointer), probe.xpointer)
                val path = href(pointer.fragment)
                val located = doms.getOrPut(path) { buildChapterDom(book.files.getValue(path)) }.locate(pointer)

                assertEquals(probe.inDocument, located.rung == XPointerRung.Full, "${book.name} ${probe.xpointer}")
                if (probe.inDocument && probe.text != null) {
                    assertEquals(probe.text, located.textAhead(probe.text.codePointCount()), "${book.name} ${probe.xpointer}")
                }
                checked++
                if (probe.inDocument) valid++
            }
        }
        assertTrue(checked > 580 && valid > 140, "checked $checked valid $valid")
    }

    @Test
    fun `a pointer is not followed past the end of its text node`() {
        val dom = buildChapterDom(page("<p>Hello <b>big</b> world</p>"))

        val rung = dom.locate(parseKoXPointer("/body/DocFragment/body/p/text()[2].99")!!)

        assertEquals(XPointerRung.OffsetDropped, rung.rung)
        assertEquals(9, rung.char)
    }

    @Test
    fun `a missing text node falls back to the start of its element`() {
        val dom = buildChapterDom(page("<p>One</p><p>Two <i>x</i></p>"))

        val located = dom.locate(parseKoXPointer("/body/DocFragment/body/p[2]/text()[5].1")!!)

        assertEquals(XPointerRung.ElementStart, located.rung)
        assertEquals(3, located.char)
    }

    @Test
    fun `an element path that stops resolving lands at the deepest element that did`() {
        val dom = buildChapterDom(page("<div>Intro</div><div><p>A</p><section><p>Deep</p></section></div>"))

        val located = dom.locate(parseKoXPointer("/body/DocFragment/body/div[2]/section/p[7]/text().1")!!)

        assertEquals(XPointerRung.ElementStart, located.rung)
        assertEquals(6, located.char)
    }

    @Test
    fun `an unknown first element lands at the chapter start`() {
        val dom = buildChapterDom(page("<div>Intro</div>"))

        val located = dom.locate(parseKoXPointer("/body/DocFragment/body/main/p/text().3")!!)

        assertEquals(XPointerRung.ChapterStart, located.rung)
        assertEquals(0, located.char)
    }

    @Test
    fun `a fragment out of range falls to KOReader's percentage as a share of the book text`() = runTest {
        val engine = engineOf("<p>aaaaaaaaaa</p>", "<p>bbbbbbbbbb</p>")

        val result = engine.toParrot("/body/DocFragment[9]/body/p/text().1", 0.75)

        assertEquals(XPointerRung.Percentage, result.rung)
        assertEquals("c2.xhtml", result.place?.href)
        assertEquals(0.5, result.place?.progression ?: -1.0, 1e-9)
    }

    @Test
    fun `no pointer and no percentage is nothing`() = runTest {
        val engine = engineOf("<p>a</p>")

        assertEquals(XPointerRung.None, engine.toParrot("not a pointer", null).rung)
        assertNull(engine.toParrot(null, null).place)
        assertEquals(XPointerRung.Percentage, engine.toParrot("junk", 0.0).rung)
    }

    @Test
    fun `a spine item that is not XHTML lands at its start`() = runTest {
        val engine = XPointerEngine(listOf("a.xhtml", "pic.jpg")) { href -> if (href == "a.xhtml") page("<p>x</p>") else "\u0000\u0001binary" }

        val result = engine.toParrot("/body/DocFragment[2]/body/div/img.0", 0.5)

        assertEquals(XPointerRung.ChapterStart, result.rung)
        assertEquals("pic.jpg", result.place?.href)
    }

    @Test
    fun `whitespace in pretty printed markup is counted the way KOReader counts it`() {
        val dom = buildChapterDom(page("\n  <div>\n   <p>\n   One   two\n   <em>three</em>\n  </p>\n  <p>x</p>\n </div>\n"))

        assertEquals(" One two ".length + "three".length + " ".length + 1, dom.total)
        assertEquals(" One two ", dom.locate(parseKoXPointer("/body/DocFragment/body/div/p[1]/text()[1].0")!!).textAhead(20))
    }

    @Test
    fun `a non breaking space counts as one character and is not collapsed`() {
        val dom = buildChapterDom(page("<p>a&nbsp;&nbsp;b</p>"))

        assertEquals(4, dom.total)
    }

    @Test
    fun `offsets count code points not UTF-16 units`() {
        val dom = buildChapterDom(page("<p>𝔄😀x</p>"))

        val located = dom.locate(parseKoXPointer("/body/DocFragment/body/p/text().2")!!)

        assertEquals(3, dom.total)
        assertEquals(2, located.char)
        assertEquals("x", located.textAhead(1))
    }

    @Test
    fun `a pre block keeps its lines`() {
        val dom = buildChapterDom(page("<pre>a\n  b</pre>"))

        assertEquals(5, dom.total)
    }

    @Test
    fun `script and style text in the body is kept as crengine keeps it`() {
        val dom = buildChapterDom(page("<style>p { color: red }</style><p>ab</p><script>var x = 1;</script>"))

        assertEquals("p { color: red }".length + 2 + "var x = 1;".length, dom.total)
    }

    @Test
    fun `inline runs among blocks lose their edge whitespace but keep the words`() {
        val dom = buildChapterDom(page("<div> <b>x</b> y <p>P</p> <i>z</i> </div>"))

        // run 1: "x", " y " (leading blank dropped by the parser, the blank before <p> is part of " y "), P, run 2: "z"
        assertEquals(1 + 3 + 1 + 1, dom.total)
    }

    @Test
    fun `an element only pointer lands where the element starts`() {
        val dom = buildChapterDom(page("<p>One</p><p><img src=\"a.png\"/>Two</p>"))

        val located = dom.locate(parseKoXPointer("/body/DocFragment/body/p[2]/img.0")!!)

        assertEquals(XPointerRung.Full, located.rung)
        assertEquals(3, located.char)
    }

    @Test
    fun `the quote is raw text so Readium can find it in the page`() {
        val dom = buildChapterDom(page("<p>Alpha\n      beta  gamma delta epsilon zeta eta theta</p>"))

        val quote = assertNotNull(dom.quoteAt(6))

        assertEquals("beta  gamma delt", quote.highlight)
        assertEquals("Alpha\n      ", quote.before)
    }

    @Test
    fun `a quote taken from collapsed words finds the place across a line break`() = runTest {
        val engine = engineOf("<p>First paragraph here.</p><p>Second paragraph begins at this very place.</p>")

        val pushed = assertNotNull(engine.fromParrot("c1.xhtml", null, TextQuote("here. ", "Second paragraph begins", "")))

        assertEquals("/body/DocFragment/body/p[2]/text().0", pushed.xpointer.toString())
        assertEquals(ParrotToXPointerRung.Quote, pushed.rung)
    }

    @Test
    fun `a repeated phrase is told apart by the text before it`() = runTest {
        val engine = engineOf("<p>the cat sat on the mat and the cat slept.</p>")

        val pushed = assertNotNull(engine.fromParrot("c1.xhtml", null, TextQuote("and the ", "cat slept", "")))

        assertEquals("/body/DocFragment/body/p/text().31", pushed.xpointer.toString())
    }

    @Test
    fun `a quote that is not in the chapter falls back to progression then to the chapter start`() = runTest {
        val engine = engineOf("<p>abcdefghij</p>", "<p>klmno</p>")

        val byShare = assertNotNull(engine.fromParrot("c1.xhtml", 0.5, TextQuote("", "zzzz", "")))
        val start = assertNotNull(engine.fromParrot("c2.xhtml", null, null))

        assertEquals(ParrotToXPointerRung.Progression, byShare.rung)
        assertEquals("/body/DocFragment[1]/body/p/text().5", byShare.xpointer.toString())
        assertEquals(ParrotToXPointerRung.ChapterStart, start.rung)
        assertEquals("/body/DocFragment[2]/body", start.xpointer.toString())
    }

    @Test
    fun `the end of a chapter is the end of its last text node`() = runTest {
        val engine = engineOf("<p>one</p><p>two</p>")

        val pushed = assertNotNull(engine.fromParrot("c1.xhtml", 1.0, null))

        assertEquals("/body/DocFragment/body/p[2]/text().3", pushed.xpointer.toString())
    }

    @Test
    fun `a chapter with no text pushes the chapter start pointer`() = runTest {
        val engine = engineOf("<div><img src=\"a.png\"/></div>", "<p>x</p>")

        val pushed = assertNotNull(engine.fromParrot("c1.xhtml", 0.4, null))

        assertEquals(ParrotToXPointerRung.ChapterStart, pushed.rung)
        assertEquals("/body/DocFragment[1]/body", pushed.xpointer.toString())
    }

    @Test
    fun `a single item book writes no DocFragment index and a href outside the spine is nothing`() = runTest {
        val engine = engineOf("<p>one</p>")

        assertEquals("/body/DocFragment/body/p/text().1", engine.fromParrot("c1.xhtml", 1.0 / 3, null)?.xpointer.toString())
        assertNull(engine.fromParrot("other.xhtml", 0.0, null))
    }

    @Test
    fun `an index is written where a same name sibling exists and text gets one only beside other text`() = runTest {
        val engine = engineOf("<div><p>a</p><p>b <i>c</i> d</p><span>s</span></div>", "<p>x</p>")

        suspend fun at(char: Int) = engine.fromParrot("c1.xhtml", char / 7.0, null)?.xpointer.toString()

        assertEquals("/body/DocFragment[1]/body/div/p[1]/text().0", at(0))
        assertEquals("/body/DocFragment[1]/body/div/p[2]/text()[1].1", at(2))
        assertEquals("/body/DocFragment[1]/body/div/p[2]/i/text().0", at(3))
        assertEquals("/body/DocFragment[1]/body/div/p[2]/text()[2].1", at(5))
        assertEquals("/body/DocFragment[1]/body/div/span/text().0", at(6))
    }

    @Test
    fun `every character of a busy chapter pushes to a pointer that pulls back to the same character`() = runTest {
        val emoji = "\uD83D\uDE00" // a surrogate pair; inside a raw string a backslash escape would stay 6 plain characters
        val body = """
            <div class="a"><h1>Title &amp; more</h1>
              <p>Plain <em>emph <b>bold</b> tail</em> end<br/>after break <span>s1</span><span>s2</span> ${emoji} x</p>
              <ul><li>one</li><li>two <i>i</i></li></ul>
              <div><div><p>deep</p></div></div>
              mixed text <p>between</p> more mixed <img src="a.png"/> tail
            </div>
            <p>Last &nbsp;one</p>
        """.trimIndent()
        val engine = engineOf(body)
        val total = buildChapterDom(page(body)).total
        assertTrue(body.contains(emoji) && !body.contains("\\uD83D"), "the emoji must be a real surrogate pair")

        for (char in 0 until total) {
            val pushed = assertNotNull(engine.fromParrot("c1.xhtml", char.toDouble() / total, null), "char $char")
            val pulled = assertNotNull(engine.toParrot(pushed.xpointer.toString(), null).place, "char $char ${pushed.xpointer}")
            assertEquals(char, (pulled.progression * total + 0.5).toInt(), "char $char via ${pushed.xpointer}")
            val quoted = assertNotNull(engine.fromParrot("c1.xhtml", char.toDouble() / total, pulled.quote), "char $char")
            val viaQuote = assertNotNull(engine.toParrot(quoted.xpointer.toString(), null).place, "char $char")
            assertEquals(char, (viaQuote.progression * total + 0.5).toInt(), "char $char by quote ${quoted.xpointer} quote ${pulled.quote} pushed ${pushed.xpointer}")
        }
    }

    private val astral = "\uD835\uDD04\uD83D\uDE00" // MATHEMATICAL FRAKTUR A and a grinning face: two characters, four UTF-16 units

    @Test
    fun `an astral character is one character when pushing by progression and by quote`() = runTest {
        val engine = engineOf("<p>${astral}x y</p>", "<p>z</p>")

        val byShare = assertNotNull(engine.fromParrot("c1.xhtml", 2.0 / 5, null))
        val byQuote = assertNotNull(engine.fromParrot("c1.xhtml", null, TextQuote(astral, "x y", "")))
        val onTheFace = assertNotNull(engine.fromParrot("c1.xhtml", null, TextQuote("\uD835\uDD04", "\uD83D\uDE00x", "")))

        assertEquals("/body/DocFragment[1]/body/p/text().2", byShare.xpointer.toString())
        assertEquals("/body/DocFragment[1]/body/p/text().2", byQuote.xpointer.toString())
        assertEquals("/body/DocFragment[1]/body/p/text().1", onTheFace.xpointer.toString())
    }

    @Test
    fun `an astral character at the end of a chapter pushes as the end of its node`() = runTest {
        val engine = engineOf("<p>a$astral</p>")

        val pushed = assertNotNull(engine.fromParrot("c1.xhtml", 1.0, null))

        assertEquals("/body/DocFragment/body/p/text().3", pushed.xpointer.toString())
    }

    @Test
    fun `a quote never cuts an astral character in half`() {
        val lead = "\uD83D\uDE00".repeat(40) // 80 UTF-16 units before the place, more than the context
        val dom = buildChapterDom(page("<p>${lead}0123456789abcdef$astral$astral</p>"))

        val atFirst = assertNotNull(dom.quoteAt(40))
        val atLast = assertNotNull(dom.quoteAt(dom.total - 1))

        assertEquals("0123456789abcdef", atFirst.highlight)
        assertEquals("\uD83D\uDE00".repeat(16), atFirst.before)
        assertEquals(astral + astral, atFirst.after)
        assertEquals("\uD83D\uDE00", atLast.highlight)
        assertTrue(atLast.before.length % 2 == 0 && atLast.before.first().isHighSurrogate(), "before: ${atLast.before.map { it.code }}")
        listOf(atFirst, atLast).forEach { quote ->
            listOf(quote.before, quote.highlight, quote.after).forEach { part ->
                assertTrue(part.isEmpty() || !part.first().isLowSurrogate() && !part.last().isHighSurrogate(), "cut pair in '${part.map { it.code }}'")
            }
        }
    }

    @Test
    fun `a quote starting on an astral character is found by the pull and push round trip`() = runTest {
        val engine = engineOf("<p>one ${astral}two ${astral}three</p>")

        val place = assertNotNull(engine.toParrot("/body/DocFragment/body/p/text().12", null).place)
        val back = assertNotNull(engine.fromParrot("c1.xhtml", place.progression, place.quote))

        assertEquals("/body/DocFragment/body/p/text().12", back.xpointer.toString())
    }
}

class CrengineTextRulesTest {

    private fun total(body: String) = buildChapterDom(page(body)).total

    private fun textOf(body: String, pointer: String, length: Int = 40): String? =
        buildChapterDom(page(body)).locate(parseKoXPointer(pointer)!!).textAhead(length)

    @Test
    fun `a comment splits a run of text into two nodes as KOReader does`() {
        val body = "<p>Alpha <!-- c --> beta</p>"

        assertEquals("Alpha ", textOf(body, "/body/DocFragment/body/p/text()[1].0"))
        assertEquals(" beta", textOf(body, "/body/DocFragment/body/p/text()[2].0"))
        assertEquals(XPointerRung.Full, buildChapterDom(page(body)).locate(parseKoXPointer("/body/DocFragment/body/p/text()[2].5")!!).rung)
        assertEquals(XPointerRung.ElementStart, buildChapterDom(page(body)).locate(parseKoXPointer("/body/DocFragment/body/p/text()[3].0")!!).rung)
    }

    @Test
    fun `two comments in a row and a comment before the first word leave no empty node`() {
        val body = "<p><!-- first -->Start</p><p>one<!-- a --><!-- b -->two<b>x</b><!-- c --> y</p>"

        assertEquals("Start", textOf(body, "/body/DocFragment/body/p[1]/text().0"))
        assertEquals("one", textOf(body, "/body/DocFragment/body/p[2]/text()[1].0"))
        assertEquals("two", textOf(body, "/body/DocFragment/body/p[2]/text()[2].0"))
        assertEquals(" y", textOf(body, "/body/DocFragment/body/p[2]/text()[3].0"))
    }

    @Test
    fun `a CDATA section is its own node with its markup characters as text`() {
        val body = "<p>Gamma <![CDATA[ <delta> & ]]> epsilon</p>"

        assertEquals(" <delta> & ", textOf(body, "/body/DocFragment/body/p/text()[2].0"))
        assertEquals(" epsilon", textOf(body, "/body/DocFragment/body/p/text()[3].0"))
        assertEquals("Gamma ".length + " <delta> & ".length + " epsilon".length, total(body))
    }

    @Test
    fun `entities outside the old short list decode like KOReader`() {
        val body = "<p>Caf&Eacute; &euro;5 &times; 3 &frac12; &hearts; &nbsp;x &#x1D504; &#8364; &#150; &bogus; end</p>"

        assertEquals("CafÉ €5 × 3 ½ ♥ \u00A0x \uD835\uDD04 € – &bogus; end", textOf(body, "/body/DocFragment/body/p/text().0", 60))
    }

    @Test
    fun `rare entities and two code point entities come from the full table`() {
        // HTML5 names: a letter in the Arabic block, a mathematical script, and NotEqualTilde (two code points).
        assertEquals("\u2242\u0338", textOf("<p>&NotEqualTilde;</p>", "/body/DocFragment/body/p/text().0", 5))
        assertEquals("\u00C6\u2208\u03C0", textOf("<p>&AElig;&in;&pi;</p>", "/body/DocFragment/body/p/text().0", 5))
        assertEquals(2, total("<p>&NotEqualTilde;</p>"))
        assertEquals(1, total("<p>&zwj;</p>"))
    }

    @Test
    fun `entities are decoded after blanks collapse so an entity blank never collapses`() {
        val body = "<p>a&#32;&#32;b&#10;c  d&#12;e</p>"

        assertEquals("a  b\nc d\u000Ce", textOf(body, "/body/DocFragment/body/p/text().0"))
        assertEquals(10, total(body))
    }

    @Test
    fun `an ampersand that starts no entity is dropped with the character after it`() {
        // KOReader: "Fish & chips AT&T x" is "Fish chips AT&T x"
        assertEquals("Fish chips AT&T x", textOf("<p>Fish & chips AT&T x</p>", "/body/DocFragment/body/p/text().0"))
    }

    @Test
    fun `only space tab CR and LF collapse a form feed vertical tab no break space and em space are characters`() {
        val body = "<p>F\u000CG\u000BH em\u2003sp\u00A0nb zw\u200Bz</p>"

        assertEquals("F\u000CG\u000BH em\u2003sp\u00A0nb zw\u200Bz", textOf(body, "/body/DocFragment/body/p/text().0"))
        assertEquals(1, total("<p>\u000C</p>"))
        assertEquals(3, total("<p> \u000C \n\t </p>")) // a space, the form feed, one space: the blank runs around it collapse
    }

    @Test
    fun `CR and LF and tab in the markup are blanks that collapse with spaces`() {
        assertEquals("a b c", textOf("<p>a \r\n\t b\r\nc</p>", "/body/DocFragment/body/p/text().0"))
    }

    @Test
    fun `pre keeps its lines and expands tabs to eight columns`() {
        assertEquals("a       b\n        c", textOf("<pre>a\tb\n\tc</pre>", "/body/DocFragment/body/pre/text().0", 40))
    }

    @Test
    fun `a text run of 8192 characters or more is cut after the last blank into several nodes`() {
        val words = (0 until 1800).joinToString(" ") { "lorem" + it.toString().padStart(5, '0') }
        val dom = buildChapterDom(page("<p>$words</p>"))

        val first = dom.locate(parseKoXPointer("/body/DocFragment/body/p/text()[1].8184")!!)
        val beyond = dom.locate(parseKoXPointer("/body/DocFragment/body/p/text()[1].8185")!!)
        val second = dom.locate(parseKoXPointer("/body/DocFragment/body/p/text()[2].0")!!)

        assertEquals(XPointerRung.Full, first.rung)
        assertEquals(XPointerRung.OffsetDropped, beyond.rung)
        assertEquals(8184, second.char)
        assertEquals("lorem00744", second.textAhead(10))
        assertEquals(words.length, dom.total)
    }
}

private fun String.codePointCount(): Int = cpLength(this)
