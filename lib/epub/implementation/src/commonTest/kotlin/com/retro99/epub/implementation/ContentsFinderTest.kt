package com.retro99.epub.implementation

import com.retro99.epub.api.FoundContentsMethod
import com.retro99.epub.implementation.text.markupTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * toc-fallback: the chapters Parrot finds when a book's own list is useless. Every fixture is
 * made-up text; the owner-book one copies only the structure of a calibre 0.8.32 conversion.
 */
class ContentsFinderTest {

    private fun page(body: String) =
        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title></head><body class="calibre">$body</body></html>"""

    private fun body(count: Int, word: String = "Body") =
        (1..count).joinToString("\n") { """<p class="calibre2">$word paragraph $it runs on long enough to be ordinary reading text in this made up book.</p>""" }

    private val titlePage = ContentsFile("titlepage.xhtml", page("""<div><img src="cover.jpeg" alt=""/></div>"""))

    // --- level 2: headings

    @Test
    fun `real headings h1 to h3 give the list with their levels`() {
        val found = ContentsFinder.find(
            listOf(
                titlePage,
                ContentsFile("a.xhtml", page("<h1>The First Part</h1>${body(5)}<h2 id=\"s1\">A Smaller Piece</h2>${body(5)}")),
                ContentsFile("b.xhtml", page("<h1>The Second Part</h1>${body(5)}<h3>A Tiny Piece</h3>${body(3)}")),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.HEADINGS, found.method)
        assertEquals(listOf("The First Part", "A Smaller Piece", "The Second Part", "A Tiny Piece"), found.chapters.map { it.title })
        assertEquals(listOf(0, 1, 0, 2), found.chapters.map { it.level })
        assertEquals(listOf("parrot-toc-h1-0", "s1", "parrot-toc-h1-0", "parrot-toc-h3-0"), found.chapters.map { it.anchorId })
        assertEquals(listOf("a.xhtml", "a.xhtml", "b.xhtml", "b.xhtml"), found.chapters.map { it.href })
    }

    @Test
    fun `one heading in the whole book falls through to one entry per file`() {
        val found = ContentsFinder.find(
            listOf(
                titlePage,
                ContentsFile("a.xhtml", page("<h1>Only Heading</h1>${body(8)}")),
                ContentsFile("b.xhtml", page(body(8))),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.FILES, found.method)
        assertEquals(listOf("a.xhtml", "b.xhtml"), found.chapters.map { it.href })
        assertEquals(listOf(null, null), found.chapters.map { it.anchorId })
        assertEquals(listOf(null, null), found.chapters.map { it.title })
    }

    // --- level 3: chapter-like lines

    @Test
    fun `letter spaced part titles become Part One and Part Two`() {
        val found = ContentsFinder.find(
            listOf(
                titlePage,
                ContentsFile("a.xhtml", page("""<p class="calibre4"><span class="calibre6">PART O N E</span></p>${body(6)}""")),
                ContentsFile("b.xhtml", page("""<p class="calibre4"><span class="calibre6">P A R T T W O</span></p>${body(6)}""")),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.CHAPTER_LINES, found.method)
        assertEquals(listOf("Part One", "Part Two"), found.chapters.map { it.title })
    }

    @Test
    fun `a part name after one empty line still joins the part title`() {
        val empty = """<p class="calibre2"><span class="calibre6"> </span></p>"""
        val name = { text: String -> """<p class="calibre4"><span class="calibre6"><span class="bold">$text</span></span></p>""" }
        val found = ContentsFinder.find(
            listOf(
                titlePage,
                ContentsFile("a.xhtml", page(name("PART THREE") + name("Making Up Names") + body(6))),
                ContentsFile("b.xhtml", page(name("PART FOUR ") + empty + name("Being Kind: How to") + name("Plant a Garden") + body(6))),
            ),
        )
        assertNotNull(found)
        assertEquals(listOf("Part Three: Making Up Names", "Part Four: Being Kind: How to Plant a Garden"), found.chapters.map { it.title })
    }

    @Test
    fun `chapter keyword lines keep the title written after the number`() {
        val found = ContentsFinder.find(
            listOf(
                ContentsFile("a.xhtml", page("""<p class="c">Chapter 1: The Long Road</p>${body(6)}<p class="c">CHAPTER II</p>${body(6)}""")),
                ContentsFile("b.xhtml", page("""<p class="c">Chapter Three. A Quiet House</p>${body(6)}<p class="c">Epilogue</p>${body(3)}""")),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.CHAPTER_LINES, found.method)
        assertEquals(listOf("Chapter 1: The Long Road", "Chapter II", "Chapter Three: A Quiet House", "Epilogue"), found.chapters.map { it.title })
        assertEquals(listOf(0, 0, 0, 0), found.chapters.map { it.level })
    }

    @Test
    fun `an in-book contents page listing chapters is not taken for the chapters`() {
        val contents = (1..5).joinToString("") { """<p class="toc">Chapter $it</p>""" }
        val found = ContentsFinder.find(
            listOf(
                ContentsFile("toc.xhtml", page(contents + body(1))),
                ContentsFile("a.xhtml", page("""<p class="c">Chapter 1</p>${body(6)}<p class="c">Chapter 2</p>${body(6)}""")),
            ),
        )
        assertNotNull(found)
        assertEquals(listOf("a.xhtml", "a.xhtml"), found.chapters.map { it.href })
        assertEquals(listOf("Chapter 1", "Chapter 2"), found.chapters.map { it.title })
    }

    @Test
    fun `words that only start like a keyword are not chapters`() {
        val found = ContentsFinder.find(
            listOf(
                ContentsFile("a.xhtml", page("""<p class="c">Bookkeeping</p>${body(6)}<p class="c">Parti pris</p>${body(6)}<p class="c">Sectioned off</p>${body(6)}""")),
            ),
        )
        assertTrue(found == null || found.method != FoundContentsMethod.CHAPTER_LINES, "found $found")
    }

    /** The owner's calibre 0.8.32 conversion, structure only (QA: no h1-h6, no ids, one NCX entry). */
    private fun ownerLikeBook(): List<ContentsFile> {
        fun part(spaced: String, vararg name: String, bold: Boolean = false) = buildString {
            val open = if (bold) """<span class="calibre6"><span class="bold">""" else """<span class="calibre6">"""
            val close = if (bold) "</span></span>" else "</span>"
            append("""<p class="calibre4">$open$spaced$close</p>""")
            name.forEach { append("""<p class="calibre4">$open$it$close</p>""") }
            append("""<p class="calibre4"><span class="calibre6"> </span></p>""")
        }
        fun chapter(number: Int, vararg title: String) = buildString {
            append("""<p class="calibre4"><span class="calibre5"><span class="bold">$number</span></span></p>""")
            title.forEach { append("""<p class="calibre4"><span class="bold">$it</span></p>""") }
            append("""<p class="calibre4"><span class="bold"> </span></p>""")
        }
        fun principle(number: Int) =
            """<p class="calibre4"><span class="bold">PRINCIPLE $number</span></p><p class="calibre4"><span class="bold">Do the made up thing number $number.</span></p>"""
        val front = """<p class="calibre4"><span class="calibre5">MADE UP</span></p><p class="calibre4"><span class="calibre3"><span class="bold">SOME PUBLISHER</span></span></p>""" +
            """<p class="calibre4"><span class="calibre6">Preface</span></p><p class="calibre4"><span class="calibre6">to a Later Edition</span></p>${body(8, "Preface")}"""
        return listOf(
            ContentsFile("titlepage.xhtml", page("""<div class="calibre1"><img src="cover.jpeg" alt=""/></div>""")),
            ContentsFile(
                "Book_split_000.html",
                page(
                    front + part("PART O N E", "Amber Notes on", "Silver Thistles") +
                        chapter(1, "“WHEN THE KETTLE SINGS", "BRING THE BLUE", "LANTERNS”") + body(10) + principle(1) +
                        chapter(2, "THE BASALT STAIRS OF") + body(10) + principle(2),
                ),
            ),
            ContentsFile(
                "Book_split_001.html",
                page(
                    """<p class="calibre4"><span class="calibre6"><span class="bold">Short Notes</span></span></p>""" + principle(1) + principle(2) +
                        part("PART TWO", "Cobalt Kettles", "Hum", bold = true) +
                        chapter(1, "CLOVER ON THE WINDOWSILL") + body(10) + principle(1) +
                        chapter(2, "A RIBBON FOR THE", "MARBLE GATE") + body(10) + principle(2) +
                        chapter(3, "IF THE HARBOUR FREEZES, WE", "WAIT") + body(10),
                ),
            ),
            ContentsFile("Book_split_002.html", page(part("Part THREE", "The Orchard Behind", "the Mill", bold = true) + chapter(1, "THE KETTLE RUNS DRY") + body(12))),
            ContentsFile("Book_split_003.html", page(part("PART FOUR ", "Sparrows in Winter", bold = true) + chapter(1, "THE MILL WHEEL TURNS") + body(10) + chapter(2, "SAY IT LATER") + body(10))),
        )
    }

    @Test
    fun `owner book structure gives parts with numbered chapters nested under them`() {
        val found = ContentsFinder.find(ownerLikeBook(), listOf(".bold {\n    font-weight: bold\n    }"))
        assertNotNull(found)
        assertEquals(FoundContentsMethod.CHAPTER_LINES, found.method)
        assertEquals(
            listOf(
                "Preface to a Later Edition",
                "Part One: Amber Notes on Silver Thistles",
                "1. “When the Kettle Sings Bring the Blue Lanterns”",
                "2. The Basalt Stairs Of",
                "Part Two: Cobalt Kettles Hum",
                "1. Clover on the Windowsill",
                "2. A Ribbon for the Marble Gate",
                "3. If the Harbour Freezes, We Wait",
                "Part Three: The Orchard Behind the Mill",
                "1. The Kettle Runs Dry",
                "Part Four: Sparrows in Winter",
                "1. The Mill Wheel Turns",
                "2. Say It Later",
            ),
            found.chapters.map { it.title },
        )
        assertEquals(listOf(0, 0, 1, 1, 0, 1, 1, 1, 0, 1, 0, 1, 1), found.chapters.map { it.level })
        assertTrue(found.chapters.none { it.href == "titlepage.xhtml" })
        assertTrue(found.chapters.all { it.anchorId!!.startsWith("parrot-toc-p-") })
    }

    @Test
    fun `bare numbers out of sequence are not chapters`() {
        val pageNumber = { n: Int -> """<p class="c">$n</p><p class="c">THE RUNNING HEAD OF THE BOOK</p>""" }
        val found = ContentsFinder.find(
            listOf(ContentsFile("a.xhtml", page(pageNumber(37) + body(4) + pageNumber(38) + body(4) + pageNumber(40) + body(4)))),
        )
        assertTrue(found == null || found.method != FoundContentsMethod.CHAPTER_LINES, "found $found")
    }

    // --- level 4: title-styled lines

    @Test
    fun `bold title lines spaced through the book are found when nothing else is`() {
        val title = { t: String -> """<p class="t">$t</p>""" }
        val found = ContentsFinder.find(
            listOf(
                ContentsFile("a.xhtml", page(title("The Lantern Keeper") + body(25) + title("Night on the Hill") + body(25))),
                ContentsFile("b.xhtml", page(title("Morning Comes") + body(25))),
            ),
            listOf("p.t { font-weight: 700; text-align: center }"),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.TITLE_LINES, found.method)
        assertEquals(listOf("The Lantern Keeper", "Night on the Hill", "Morning Comes"), found.chapters.map { it.title })
    }

    @Test
    fun `a bold word inside a sentence is not a title`() {
        val found = ContentsFinder.find(
            listOf(
                ContentsFile(
                    "a.xhtml",
                    page((1..40).joinToString("") { """<p class="calibre2">She said it was <b>never</b> going to work out $it.</p>""" }),
                ),
                ContentsFile("b.xhtml", page(body(30))),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.FILES, found.method)
    }

    @Test
    fun `a run of bold short lines in a row is a list and not titles`() {
        val list = (1..8).joinToString("") { """<p><b>Item number $it</b></p>""" }
        val found = ContentsFinder.find(
            listOf(
                ContentsFile("a.xhtml", page(body(30) + list + body(30))),
                ContentsFile("b.xhtml", page(body(30) + list + body(30))),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.FILES, found.method)
    }

    @Test
    fun `bold lines too close together are not all titles`() {
        val title = { t: String -> """<p><strong>$t</strong></p>""" }
        val found = ContentsFinder.find(
            listOf(ContentsFile("a.xhtml", page(title("First Title") + body(30) + title("Second Title") + body(1) + title("Third Title") + body(30)))),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.TITLE_LINES, found.method)
        assertEquals(listOf("First Title", "Second Title"), found.chapters.map { it.title })
    }

    // --- level 5 and nothing

    @Test
    fun `one entry per file skips the cover and title page`() {
        val found = ContentsFinder.find(
            listOf(
                ContentsFile("cover.xhtml", page(body(20))),
                ContentsFile("titlepage.xhtml", page("<p>Made Up Title</p>")),
                ContentsFile("a.xhtml", page(body(10))),
                ContentsFile("b.xhtml", page(body(10))),
                ContentsFile("c.xhtml", page(body(10))),
            ),
        )
        assertNotNull(found)
        assertEquals(FoundContentsMethod.FILES, found.method)
        assertEquals(listOf("a.xhtml", "b.xhtml", "c.xhtml"), found.chapters.map { it.href })
        assertEquals(listOf(0.0, 0.0, 0.0), found.chapters.map { it.progression })
    }

    @Test
    fun `a single file with no titles finds nothing`() {
        assertNull(ContentsFinder.find(listOf(titlePage, ContentsFile("a.xhtml", page(body(40))))))
    }

    // --- anchors and quotes

    @Test
    fun `anchors count the tag in document order and the quote is the page text`() {
        val markup = page("""<p class="calibre2">Opening words.</p><div><p class="c">CHAPTER 1</p></div>${body(6)}<p class="c">Chapter 2</p>${body(6)}""")
        val found = ContentsFinder.find(listOf(ContentsFile("a.xhtml", markup)))
        assertNotNull(found)
        assertEquals(listOf("parrot-toc-p-1", "parrot-toc-p-8"), found.chapters.map { it.anchorId })
        val text = markupTree(markup).all("body").first().text
        found.chapters.forEach { chapter ->
            assertTrue((chapter.before + chapter.highlight + chapter.after) in text, "quote of ${chapter.title}")
            assertTrue(chapter.highlight.isNotBlank())
        }
        assertEquals("CHAPTER 1", found.chapters[0].highlight)
        assertTrue(found.chapters[0].progression > 0.0 && found.chapters[0].progression < found.chapters[1].progression)
    }

    @Test
    fun `titles are cleaned of spacing and capitals`() {
        assertEquals("Part One", ContentsFinder.cleanTitle("  PART   O N E "))
        assertEquals("Part IV", ContentsFinder.cleanTitle("PART IV"))
        assertEquals("The Secret of the Old Mill", ContentsFinder.cleanTitle("THE SECRET OF THE OLD MILL"))
        assertEquals("Chapter 3: A Quiet House", ContentsFinder.cleanTitle("Chapter 3: A Quiet House"))
        assertEquals("“If I Go”", ContentsFinder.cleanTitle("“IF I GO”"))
    }
}
