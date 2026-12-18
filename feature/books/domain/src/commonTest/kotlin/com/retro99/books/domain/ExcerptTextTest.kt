package com.retro99.books.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** The first lines of an own book (QA-BUG-2877): what is read from an EPUB's documents and a PDF's pages. */
class ExcerptTextTest {
    private val titlepage = """<html><head><title>Titlepage</title></head><body epub:type="frontmatter"><section epub:type="titlepage">
        <h1 epub:type="title">The Adventures of Sherlock Holmes</h1><p>By <b>Arthur Conan Doyle</b>.</p></section></body></html>"""

    private val imprint = """<html><body epub:type="frontmatter"><section epub:type="imprint"><header><h2 epub:type="title">Imprint</h2></header>
        <p>This ebook is the product of many hours of hard work by volunteers for <a href="https://standardebooks.org/">Standard Ebooks</a>, and builds on the hard work of other literature lovers.</p>
        <p>The source text and artwork in this ebook are believed to be in the United States public domain; that is, they are believed to be free of copyright restrictions.</p></section></body></html>"""

    private val scandal = """<html><head><title>A Scandal in Bohemia</title></head><body epub:type="bodymatter z3998:fiction"><article>
        <h2 epub:type="title">A Scandal in Bohemia</h2><section role="doc-chapter"><h3 epub:type="z3998:ordinal z3998:roman">I</h3>
        <p>To Sherlock Holmes she is always <em>the</em> woman. I have seldom heard him mention her under any other name. In his eyes she eclipses and predominates the whole of her sex. It was not that he felt any emotion akin to love for Irene Adler.</p>
        <p>All emotions, and that one particularly, were abhorrent to his cold, precise but admirably balanced mind.</p></section></article></body></html>"""

    private fun docs(vararg html: String) = html.asSequence().map(::excerptDocumentFromHtml)

    @Test
    fun `a document is read as its heading and its paragraphs with tags and entities gone`() {
        val d = excerptDocumentFromHtml("<html><body><h2>Chapter &amp; Verse</h2><p>It&#8217;s <em>so</em>\n  quiet&nbsp;here.</p></body></html>")
        assertEquals("Chapter & Verse", d.heading)
        assertEquals(listOf("It’s so quiet here."), d.paragraphs)
    }

    @Test
    fun `a roman numeral heading is not the section name`() {
        assertEquals("A Scandal in Bohemia", excerptDocumentFromHtml(scandal).heading)
    }

    @Test
    fun `title page and imprint are front matter`() {
        assertTrue(excerptDocumentFromHtml(titlepage).frontMatter)
        assertTrue(excerptDocumentFromHtml(imprint).frontMatter)
        assertFalse(excerptDocumentFromHtml(scandal).frontMatter)
    }

    @Test
    fun `the first lines skip front matter and name the section`() {
        val lines = assertNotNull(firstExcerpt(docs(titlepage, imprint, scandal)))
        assertEquals("A Scandal in Bohemia", lines.section)
        assertTrue(lines.text.startsWith("To Sherlock Holmes she is always the woman. I have seldom heard him mention her under any other name."), lines.text)
    }

    @Test
    fun `the lines are whole sentences and stay short`() {
        val lines = assertNotNull(firstExcerpt(docs(scandal)))
        assertTrue(lines.text.length in 100..900, "${lines.text.length}: ${lines.text}")
        assertTrue(lines.text.endsWith("."), lines.text)
    }

    @Test
    fun `a document with no heading still gives lines and no section`() {
        val lines = assertNotNull(firstExcerpt(docs("<html><body><p>I had called upon my friend one day in the autumn of last year and found him in deep conversation with a very stout gentleman.</p></body></html>")))
        assertNull(lines.section)
        assertTrue(lines.text.startsWith("I had called upon my friend"))
    }

    @Test
    fun `a book of front matter only has no lines`() {
        assertNull(firstExcerpt(docs(titlepage, imprint)))
    }

    @Test
    fun `an epigraph too short to read is passed over for the chapter after it`() {
        val short = "<html><body><h2>Dedication</h2><p>For my mother.</p></body></html>"
        assertEquals("A Scandal in Bohemia", firstExcerpt(docs(short, scandal))?.section)
    }

    private val tocPage = "Contents\n\nBook One ........ 9\nBook Two ........ 41\nBook Three ........ 77\n"
    private val prosePage = "THE FIRST BOOK\n\nOf my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion. From the fame and memory of him that begot me I have learned both shamefastness and manlike behaviour.\n\nOf my mother I have learned to be religious."

    @Test
    fun `a pdf skips a contents page and reads the first prose page`() {
        val r = assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf("", "Meditations\nMarcus Aurelius", tocPage, prosePage)))
        assertTrue(r.text.startsWith("Of my grandfather Verus I have learned to be gentle and meek"), r.text)
        assertFalse("page" in r.text.lowercase(), r.text)
    }

    @Test
    fun `lines broken inside a paragraph are joined and a split word is whole again`() {
        val r = assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf("Of my grandfather Verus I have learned to be gen-\ntle and meek, and to refrain from all\nanger and passion. From the fame and memory of him that begot me.")))
        assertTrue(r.text.startsWith("Of my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion."), r.text)
    }

    @Test
    fun `pages with no text at all are a scanned pdf`() {
        assertEquals(BookExcerpt.NoText, excerptFromPdfPages(sequenceOf("", " \n", "", "")))
        assertEquals(BookExcerpt.NoText, excerptFromPdfPages(emptySequence()))
    }

    private val numbered = "1. Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do: once or twice she had peeped into the book her sister was reading, but it had no pictures or conversations in it, and what is the use of a book, thought Alice, without pictures or conversations? Marker001."

    @Test
    fun `a paragraph number is not a sentence of its own`() {
        assertEquals(2, splitSentences("1. Alice was beginning to get tired. She slept.").size)
        val r = assertNotNull(firstExcerpt(sequenceOf(ExcerptDocument("Chapter One", listOf(numbered), false))))
        assertTrue(r.text.startsWith("Alice was beginning to get very tired of sitting"), r.text)
    }

    @Test
    fun `a short first piece followed by one long sentence still reads the long sentence`() {
        val long = "Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do: once or twice she had peeped into the book her sister was reading, but it had no pictures or conversations in it, and what is the use of a book, thought Alice, without pictures or conversations?"
        val r = shapeExcerpt("Chapter. $long")
        assertTrue(r.length > 100, r)
    }

    @Test
    fun `a pdf page of words with no punctuation is text not a scan`() {
        val page = "Parrot PDF test short - page 1\nChapter 1\ncandle feather ember amber lantern harbor pebble thistle saffron\nparrot river meadow velvet willow marble glacier linen quiet"
        val r = assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf(page)))
        assertTrue(r.text.contains("candle feather ember"), r.text)
    }

    // ---- fix round 1 (K3 K5 K6 K7)

    private fun seconds(block: () -> Unit): Double {
        val start = TimeSource.Monotonic.markNow()
        block()
        return start.elapsedNow().toDouble(DurationUnit.SECONDS)
    }

    @Test
    fun a_20_MB_single_document_is_read_in_well_under_a_second() {
        val html = "<html><body><h2>One</h2>" + "<p>It was a bright cold day in April and the clocks were striking thirteen.</p>".repeat(260_000) + "</body></html>"
        assertTrue(html.length > 20_000_000)
        var lines: BookExcerpt.Lines? = null
        val took = seconds { lines = firstExcerpt(sequenceOf(excerptDocumentFromHtml(html))) }
        assertTrue(took < 1.0, "20 MB took $took s")
        assertTrue(lines!!.text.startsWith("It was a bright cold day"))
    }

    @Test
    fun unclosed_tags_do_not_make_the_reader_quadratic() {
        val unclosedParagraphs = "<html><body>" + "<p>word ".repeat(40_000)
        val strayBrackets = "<html><body><p>" + "<a ".repeat(40_000)
        val unclosedHead = "<html><head>" + "<head ".repeat(40_000)
        val unclosedHeadings = "<html><body>" + "<h2>x ".repeat(40_000)
        for ((name, html) in listOf("p" to unclosedParagraphs, "<" to strayBrackets, "head" to unclosedHead, "h2" to unclosedHeadings)) {
            val took = seconds { excerptDocumentFromHtml(html) }
            assertTrue(took < 1.0, "unclosed $name took $took s")
        }
    }

    @Test
    fun an_unclosed_paragraph_before_a_closed_one_keeps_the_closed_one() {
        val d = excerptDocumentFromHtml("<html><body><p>first, never closed<p>A second paragraph that is closed and readable.</p></body></html>")
        assertTrue(d.paragraphs.any { it == "A second paragraph that is closed and readable." }, d.paragraphs.toString())
    }

    @Test
    fun a_running_header_with_a_page_number_is_not_the_section() {
        val page = "Parrot PDF test short - page 1\nChapter 1\ncandle feather ember amber lantern harbor pebble thistle saffron\nparrot river meadow velvet willow marble glacier linen quiet"
        assertEquals("Chapter 1", assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf(page))).section)
        val prose = "Meditations - Page 12\nTHE FIRST BOOK\n\nOf my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion. From the fame and memory of him that begot me."
        assertEquals("The First Book", assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf(prose))).section)
    }

    @Test
    fun a_pdf_page_with_only_a_page_number_above_its_text_has_no_section() {
        val body = "Of my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion. From the fame and memory of him that begot me."
        for (header in listOf("Page 3 of 90", "12", "3 / 90", "IV", "iv", "xii", "page 7")) {
            assertNull(assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf("$header\n\n$body"))).section, "[$header]")
        }
    }

    @Test
    fun a_paragraph_number_is_dropped_from_the_shown_text_but_a_year_stays() {
        val shown = assertNotNull(firstExcerpt(sequenceOf(ExcerptDocument("One", listOf(numbered), false)))).text
        assertFalse(shown.startsWith("1"), shown)
        assertEquals("Alice", shown.take(5))
        val year = assertNotNull(firstExcerpt(sequenceOf(ExcerptDocument("One", listOf("1984. It was a bright cold day in April, and the clocks were striking thirteen, as they do."), false)))).text
        assertTrue(year.startsWith("1984. It was"), year)
        val pdf = assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf("2) Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do."))).text
        assertTrue(pdf.startsWith("Alice was"), pdf)
    }

    @Test
    fun a_long_opening_gives_enough_whole_sentences_to_fill_a_tall_card() {
        val sentence = "The morning came slowly over the grey harbour and the boats moved out one by one."
        val r = assertNotNull(firstExcerpt(sequenceOf(ExcerptDocument("One", List(40) { sentence }, false))))
        assertTrue(r.text.length in 600..900, "${r.text.length}")
        assertTrue(r.text.endsWith("."), r.text)
    }

    @Test
    fun the_number_of_every_numbered_paragraph_is_dropped_not_only_the_first() {
        val first = "Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do."
        val second = "She was considering in her own mind whether the pleasure of making a daisy-chain would be worth the trouble."
        val shown = assertNotNull(firstExcerpt(sequenceOf(ExcerptDocument("One", listOf("1. $first", "2. $second"), false)))).text
        assertEquals("$first $second", shown)
    }

    // ---- fix round 2 (L2 L3)

    private fun shown(text: String) = assertNotNull(firstExcerpt(sequenceOf(ExcerptDocument("One", listOf(text), false)))).text

    @Test
    fun an_ordinal_before_a_lower_case_word_keeps_its_number() {
        val maja = "5. maja 1920 je bil lep dan in vsi so šli na izlet v hribe, kjer so pod vrhom našli star mlin."
        assertTrue(shown(maja).startsWith("5. maja 1920 je"), shown(maja))
        assertTrue(shapeExcerpt(maja).startsWith("5. maja 1920"), shapeExcerpt(maja))
        assertTrue(shown("1. Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do.").startsWith("Alice was"))
        assertTrue(shown("12) Preheat the oven to a moderate heat and grease the tin well before you begin to mix the batter.").startsWith("Preheat the oven"))
    }

    private fun pdfText(page: String) = assertIs<BookExcerpt.Lines>(excerptFromPdfPages(sequenceOf(page))).text

    @Test
    fun a_body_line_that_is_only_a_year_or_names_a_page_is_not_a_running_line() {
        val year = pdfText("It was a cold and quiet evening in the winter of the year\n1818\nwhen the old house on the hill was sold to a stranger from the coast, who came by night.")
        assertTrue(year.contains("the year 1818 when the old house"), year)
        val page = pdfText("Of all the books on the shelf he kept coming back to\npage 12 of the old ledger\nwhere the whole story of the farm was written down in a small hand.")
        assertTrue(page.contains("back to page 12 of the old ledger where"), page)
    }

    @Test
    fun a_body_line_that_is_only_di_or_mix_is_not_a_roman_numeral() {
        for (word in listOf("di", "mix", "mild", "Mix")) {
            val text = pdfText("She told the cook that the flour and the butter were ready and that he should\n$word\nthem gently together before the guests arrived at the house.")
            assertTrue(text.contains("should $word them gently"), text)
        }
    }

    @Test
    fun a_running_footer_on_the_last_line_or_alone_in_a_block_is_still_dropped() {
        val body = "Of my grandfather Verus I have learned to be gentle and meek, and to refrain from all anger and passion."
        assertEquals(body, pdfText("$body\nTitle - page 12"))
        assertEquals(body, pdfText("$body\n12"))
        assertEquals(body, pdfText("$body\n\nXIV\n\n"))
    }
}
