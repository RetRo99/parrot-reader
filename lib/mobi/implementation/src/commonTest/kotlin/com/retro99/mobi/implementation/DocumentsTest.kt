package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFormat
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** FB2, TXT, HTML and DOCX into EPUBs. The texts are from Lewis Carroll's Alice's Adventures in Wonderland (1865, public domain). */
class DocumentsTest {
    private fun convert(bytes: ByteArray, name: String) = assertIs<MobiConversion.Converted>(convertDocument(bytes, name), "expected a conversion")
    private fun epubOf(bytes: ByteArray, name: String) = TestEpub(convert(bytes, name).epub)
    private fun epubOf(text: String, name: String) = epubOf(text.encodeToByteArray(), name)
    private fun refusal(bytes: ByteArray, name: String?) = assertIs<MobiConversion.Failed>(convertDocument(bytes, name), "expected a refusal").failure
    private fun pages(e: TestEpub) = e.names.filter { Regex("OEBPS/s\\d+\\.xhtml").matches(it) }
    private fun allText(e: TestEpub) = pages(e).joinToString(" ") { e.text(it) }

    private val alice = "Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do: " +
        "once or twice she had peeped into the book her sister was reading, but it had no pictures or conversations in it."

    private val gutenberg = """
        Title: Alice's Adventures in Wonderland
        Author: Lewis Carroll
        Language: English

        CHAPTER I.
        Down the Rabbit-Hole

        $alice
        So she was considering in her own mind
        (as well as she could, for the hot day made her feel very sleepy and stupid).

        CHAPTER II.
        The Pool of Tears

        "Curiouser and curiouser!" cried Alice.
    """.trimIndent()

    @Test
    fun `a Gutenberg style TXT becomes chapters with its title and author`() {
        val c = convert(gutenberg.encodeToByteArray(), "alice.txt")
        assertEquals(MobiFormat.Text, c.metadata.format)
        assertEquals("Alice's Adventures in Wonderland", c.metadata.title)
        assertEquals(listOf("Lewis Carroll"), c.metadata.creators)
        assertEquals("en", c.metadata.language)
        val e = TestEpub(c.epub)
        assertEquals(listOf("mimetype", "META-INF/container.xml"), e.names.take(2))
        // Front matter (the header lines), then one file per chapter.
        assertEquals(3, pages(e).size)
        assertContains(e.text("OEBPS/s0002.xhtml"), "<h1>CHAPTER I. Down the Rabbit-Hole</h1>")
        assertContains(e.text("OEBPS/s0002.xhtml"), "So she was considering in her own mind (as well as she could")
        assertContains(e.text("OEBPS/s0003.xhtml"), "<h1>CHAPTER II. The Pool of Tears</h1>")
        val nav = e.text("OEBPS/nav.xhtml")
        assertContains(nav, "<a href=\"s0002.xhtml\">CHAPTER I. Down the Rabbit-Hole</a>")
        assertContains(nav, "<a href=\"s0003.xhtml\">CHAPTER II. The Pool of Tears</a>")
        assertEquals(c.epub.toList(), convert(gutenberg.encodeToByteArray(), "alice.txt").epub.toList(), "the same bytes every time")
    }

    @Test
    fun `a TXT with one line to a paragraph keeps its lines and finds Chapter lines`() {
        val text = "Chapter 1\n$alice\nShe was very tired.\nChapter 2\nThe second chapter.\n"
        val e = epubOf(text, "book.txt")
        assertEquals(2, pages(e).size)
        assertContains(e.text("OEBPS/s0001.xhtml"), "<p>She was very tired.</p>")
        assertContains(e.text("OEBPS/nav.xhtml"), ">Chapter 2</a>")
    }

    @Test
    fun `a sentence that starts with a chapter word is not a heading`() {
        val e = epubOf("Part of the problem was that Alice was small.\nBook learning was no help.\n", "x.txt")
        assertEquals(1, pages(e).size)
        assertTrue("<h1>" !in e.text("OEBPS/s0001.xhtml").replace("<h1>x</h1>", ""))
        assertContains(e.text("OEBPS/s0001.xhtml"), "<p>Part of the problem was that Alice was small.</p>")
    }

    @Test
    fun `Roman numeral and capital letter lines between blank lines are headings`() {
        val e = epubOf("I.\n\n$alice\n\nII.\n\n$alice\n\nTHE MAD TEA-PARTY\n\n$alice\n", "x.txt")
        assertEquals(3, pages(e).size)
        assertContains(e.text("OEBPS/nav.xhtml"), ">THE MAD TEA-PARTY</a>")
    }

    @Test
    fun `chapter words of German French Spanish and Russian count`() {
        for (heading in listOf("Kapitel 3", "Chapitre IV", "Capítulo 5", "Глава 7", "Prologue", "Vorwort")) {
            val e = epubOf("$heading\n\n$alice\n\nText two.\n\nText three.\n", "x.txt")
            assertContains(e.text("OEBPS/s0001.xhtml"), "<h1>$heading</h1>", message = heading)
        }
    }

    @Test
    fun `a long chapter is cut at paragraph ends below the maximum size`() {
        val paragraph = "$alice\n\n"
        val e = epubOf("Chapter 1\n\n" + paragraph.repeat(1500), "long.txt")
        val files = pages(e)
        assertTrue(files.size >= 3, "files: ${files.size}")
        for (f in files) assertTrue(e.text(f).length <= MAX_CHAPTER_CHARS + 2_000, "$f is ${e.text(f).length}")
        assertEquals(1500, files.sumOf { Regex("<p>Alice was beginning").findAll(e.text(it)).count() })
        assertContains(e.text("OEBPS/nav.xhtml"), ">Chapter 1 (2)</a>")
    }

    @Test
    fun `a TXT with no headings and no line breaks is cut into parts at sentences`() {
        val e = epubOf("$alice ".repeat(2500), "one-line.txt")
        assertTrue(pages(e).size >= 2)
        assertEquals(2500, pages(e).sumOf { Regex("Alice was beginning").findAll(e.text(it)).count() })
    }

    @Test
    fun `the title is the file name when the text names none`() {
        assertEquals("My notes", convert("Some words.".encodeToByteArray(), "My notes.txt").metadata.title)
    }

    private fun utf16(s: String, littleEndian: Boolean, bom: Boolean = true): ByteArray {
        val out = ArrayList<Byte>()
        if (bom) { if (littleEndian) { out += 0xFF.toByte(); out += 0xFE.toByte() } else { out += 0xFE.toByte(); out += 0xFF.toByte() } }
        for (c in s) {
            if (littleEndian) { out += c.code.toByte(); out += (c.code shr 8).toByte() } else { out += (c.code shr 8).toByte(); out += c.code.toByte() }
        }
        return out.toByteArray()
    }

    @Test
    fun `UTF-8 with and without a mark and UTF-16 with a mark read the same`() {
        val text = "Chapter 1\n\nSchöne Grüße, señor — “quoted” ΑΒΓ.\n"
        val expected = "Schöne Grüße, señor — “quoted” ΑΒΓ."
        val inputs = listOf(
            text.encodeToByteArray(),
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.encodeToByteArray(),
            utf16(text, littleEndian = true),
            utf16(text, littleEndian = false),
        )
        for ((n, bytes) in inputs.withIndex()) assertContains(allText(epubOf(bytes, "x.txt")), expected, message = "input $n")
    }

    @Test
    fun `Windows-1251 Russian text is told from Windows-1252 and read`() {
        val russian = "Глава 1\n\nКак Алиса провалилась в кроличью нору. Алиса начинала уже сильно уставать сидеть с сестрой на берегу.\n"
        val bytes = ByteArray(russian.length) { i ->
            val c = russian[i]
            when {
                c.code < 0x80 -> c.code.toByte()
                c == 'Ё' -> 0xA8.toByte()
                c == 'ё' -> 0xB8.toByte()
                else -> (c.code - 0x410 + 0xC0).toByte()
            }
        }
        assertTrue(looksLikeCp1251(bytes))
        assertContains(allText(epubOf(bytes, "alice.txt")), "Алиса начинала уже сильно уставать сидеть с сестрой на берегу.")
    }

    @Test
    fun `Windows-1252 accents stay Western`() {
        val bytes = "Voilà un été naïf, Zürich, Straße € and “quoted”".let { text ->
            ByteArray(text.length) { i ->
                when (val c = text[i]) { '€' -> 0x80; '“' -> 0x93; '”' -> 0x94; else -> c.code }.toByte()
            }
        }
        assertFalse(looksLikeCp1251(bytes))
        assertContains(allText(epubOf(bytes, "x.txt")), "Voilà un été naïf, Zürich, Straße € and “quoted”")
    }

    @Test
    fun `a binary file named txt is refused`() {
        assertEquals(MobiFailure.Corrupt, refusal(ByteArray(2000) { (it % 7).toByte() }, "x.txt"))
        assertEquals(MobiFailure.Corrupt, refusal("   \n\n  ".encodeToByteArray(), "empty.txt"))
    }

    @Test
    fun `a file of no known format is not converted`() {
        assertEquals(MobiFailure.NotMobi, refusal("hello".encodeToByteArray(), "x.dat"))
        assertEquals(MobiFailure.NotMobi, refusal("hello".encodeToByteArray(), null))
    }

    // ---- HTML

    @OptIn(ExperimentalEncodingApi::class)
    private val jpegDataUri = "data:image/jpeg;base64," + Base64.encode(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 1, 2, 3, 4, 5, 6, 7, 8))

    @Test
    fun `an HTML file keeps its text and title and loses scripts styles and remote pictures`() {
        val html = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Down the Rabbit-Hole</title>
            <meta name="author" content="Lewis Carroll"><style>body{background:black}</style><script>alert(1)</script></head>
            <body><h1>Down the Rabbit-Hole</h1><p style="color:red">$alice</p>
            <img src="http://example.com/cat.png" alt="A cat"><img src="$jpegDataUri" alt="Inline"><p>Second &amp; last.</p></body></html>"""
        val c = convert(html.encodeToByteArray(), "alice.html")
        assertEquals(MobiFormat.Html, c.metadata.format)
        assertEquals("Down the Rabbit-Hole", c.metadata.title)
        assertEquals(listOf("Lewis Carroll"), c.metadata.creators)
        assertEquals("en", c.metadata.language)
        val e = TestEpub(c.epub)
        val page = e.text("OEBPS/s0001.xhtml")
        assertContains(page, alice)
        assertContains(page, "Second &amp; last.")
        assertFalse("alert" in page || "background" in page || "color:red" in page || "example.com" in page, page)
        assertContains(page, "src=\"res/r00000.jpg\"")
        assertContains(e.text("OEBPS/content.opf"), "href=\"res/r00000.jpg\"")
        assertTrue(e.entries.any { it.name == "OEBPS/res/r00000.jpg" })
    }

    @Test
    fun `a long HTML file is cut at its headings and its chapters are in the contents`() {
        val html = "<html><head><title>Alice</title></head><body>" +
            (1..3).joinToString("") { "<h2>Chapter $it</h2>" + "<p>$alice</p>".repeat(20) } + "</body></html>"
        val e = epubOf(html, "alice.htm")
        assertEquals(3, pages(e).size)
        assertContains(e.text("OEBPS/nav.xhtml"), "<a href=\"s0002.xhtml\">Chapter 2</a>")
        assertContains(e.text("OEBPS/s0003.xhtml"), "<h2>Chapter 3</h2>")
    }

    @Test
    fun `a Windows-1251 HTML file names its encoding`() {
        val html = "<html><head><meta charset=\"windows-1251\"><title>T</title></head><body><p>"
        val body = byteArrayOf(0xCF.toByte(), 0xF0.toByte(), 0xE8.toByte(), 0xE2.toByte(), 0xE5.toByte(), 0xF2.toByte()) // Привет
        val bytes = html.encodeToByteArray() + body + "</p></body></html>".encodeToByteArray()
        assertContains(allText(epubOf(bytes, "x.html")), "Привет")
    }

    @Test
    fun `an HTML file with no text is refused`() {
        assertEquals(MobiFailure.Corrupt, refusal("<html><body><script>1</script></body></html>".encodeToByteArray(), "x.html"))
    }

    // ---- FB2

    private val png1x1 = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82)

    @OptIn(ExperimentalEncodingApi::class)
    private fun fb2(encoding: String = "utf-8", extraBody: String = "") = """<?xml version="1.0" encoding="$encoding"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
        <description><title-info><genre>child_tale</genre>
        <author><first-name>Lewis</first-name><last-name>Carroll</last-name></author>
        <book-title>Alice's Adventures in Wonderland</book-title>
        <annotation><p>A girl falls down a rabbit hole.</p></annotation>
        <date value="1865-11-26">1865</date><coverpage><image l:href="#cover.png"/></coverpage><lang>en</lang></title-info>
        <publish-info><publisher>Macmillan</publisher></publish-info></description>
        <body><title><p>Alice</p></title>
        <section id="c1"><title><p>Down the Rabbit-Hole</p></title><p>$alice<a l:href="#n1" type="note">[1]</a></p><empty-line/>
          <poem><stanza><v>How doth the little crocodile</v><v>Improve his shining tail</v></stanza></poem></section>
        <section><title><p>The Pool of Tears</p></title><p><emphasis>Curiouser</emphasis> and <strong>curiouser</strong>! See <a l:href="#c1">chapter one</a>.</p></section>
        $extraBody</body>
        <body name="notes"><section id="n1"><title><p>1</p></title><p>A footnote.</p></section></body>
        <binary id="cover.png" content-type="image/png">${Base64.Mime.encode(png1x1)}</binary></FictionBook>"""

    // The XML parser (Ksoup) reads no DTD: declared entities are not expanded and nothing is fetched. These pin that.
    private fun fb2WithDtd(dtd: String, paragraph: String) =
        fb2(extraBody = "<section><p>$paragraph</p></section>").replace("<FictionBook", "<!DOCTYPE FictionBook [$dtd]>\n<FictionBook")

    @Test
    fun `a billion laughs FB2 converts without expanding the entities`() {
        val levels = (1..9).joinToString("\n") { n -> "<!ENTITY l$n \"" + "&l${n - 1};".repeat(10) + "\">" }
        val c = convert(fb2WithDtd("<!ENTITY l0 \"lol\">\n$levels", "&l9;").encodeToByteArray(), "laughs.fb2")
        assertTrue(c.epub.size < 100_000, "the EPUB is ${c.epub.size} bytes")
        assertFalse("lollol" in allText(TestEpub(c.epub)))
    }

    @Test
    fun `an FB2 with an external entity reads no file and fetches nothing`() {
        val dtd = "<!ENTITY xxe SYSTEM \"file:///etc/hosts\"><!ENTITY web SYSTEM \"http://127.0.0.1:9/x\">"
        val text = allText(epubOf(fb2WithDtd(dtd, "A&xxe;B&web;C").encodeToByteArray(), "xxe.fb2"))
        assertFalse("localhost" in text || "127.0.0.1" in text, text)
    }

    @Test
    fun `an FB2 entity declared in its own DTD is not expanded`() {
        assertFalse("TOPSECRET" in allText(epubOf(fb2WithDtd("<!ENTITY secret \"TOPSECRET\">", "x&secret;y").encodeToByteArray(), "own.fb2")))
    }

    @Test
    fun `an FB2 file gets its title author cover chapters and footnotes`() {
        val c = convert(fb2().encodeToByteArray(), "alice.fb2")
        assertEquals(MobiFormat.Fb2, c.metadata.format)
        assertEquals("Alice's Adventures in Wonderland", c.metadata.title)
        assertEquals(listOf("Lewis Carroll"), c.metadata.creators)
        assertEquals("en", c.metadata.language)
        assertEquals("Macmillan", c.metadata.publisher)
        assertEquals("A girl falls down a rabbit hole.", c.metadata.description)
        assertTrue(c.metadata.hasCover)
        val e = TestEpub(c.epub)
        assertContentEquals(png1x1, e.entries.first { it.name == "OEBPS/res/r00000.png" }.body)
        assertContains(e.text("OEBPS/content.opf"), "properties=\"cover-image\"")
        assertContains(e.text("OEBPS/content.opf"), "<dc:date>1865-11-26</dc:date>")
        // Front title, two chapters, notes.
        val nav = e.text("OEBPS/nav.xhtml")
        for (label in listOf("Down the Rabbit-Hole", "The Pool of Tears", "Notes")) assertContains(nav, ">$label</a>", message = label)
        val chapter1 = e.text("OEBPS/s0002.xhtml")
        assertContains(chapter1, "<h1>Down the Rabbit-Hole</h1>")
        assertContains(chapter1, "How doth the little crocodile")
        assertContains(chapter1, "<a href=\"s0004.xhtml#n1\">[1]</a>")
        assertContains(e.text("OEBPS/s0003.xhtml"), "<em>Curiouser</em> and <strong>curiouser</strong>")
        assertContains(e.text("OEBPS/s0003.xhtml"), "<a href=\"s0002.xhtml#c1\">chapter one</a>")
        assertContains(e.text("OEBPS/s0004.xhtml"), "A footnote.")
    }

    @Test
    fun `an FB2 declared Windows-1251 is read in it`() {
        val xml = fb2(encoding = "windows-1251").replace("A girl falls down a rabbit hole.", "@@")
        val bytes = xml.encodeToByteArray().let { b ->
            val at = b.decodeToString().indexOf("@@")
            b.copyOfRange(0, at) + byteArrayOf(0xCF.toByte(), 0xF0.toByte(), 0xE8.toByte(), 0xE2.toByte(), 0xE5.toByte(), 0xF2.toByte()) + b.copyOfRange(at + 2, b.size)
        }
        assertEquals("Привет", convert(bytes, "x.fb2").metadata.description)
    }

    @Test
    fun `a section past the size limit is split by its own sections`() {
        val inner = (1..4).joinToString("") { "<section><title><p>Part $it</p></title>" + "<p>${alice.repeat(50)}</p>".repeat(6) + "</section>" }
        val xml = "<FictionBook><description><title-info><book-title>Big</book-title></title-info></description><body>" +
            "<section><title><p>Whole</p></title>$inner</section></body></FictionBook>"
        val e = epubOf(xml, "big.fb2")
        assertTrue(pages(e).size >= 4, "files: ${pages(e).size}")
        val nav = e.text("OEBPS/nav.xhtml")
        assertContains(nav, ">Whole</a><ol>")
        for (n in 1..4) assertContains(nav, ">Part $n</a>")
    }

    @Test
    fun `XML that is not a FictionBook is refused`() {
        assertEquals(MobiFailure.Corrupt, refusal("<?xml version=\"1.0\"?><html><body>hi</body></html>".encodeToByteArray(), "x.fb2"))
        assertEquals(MobiFailure.Corrupt, refusal("<FictionBook><description/><body/></FictionBook>".encodeToByteArray(), "x.fb2"))
    }

    // ---- ZIP: FB2.zip and DOCX

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val z = EpubZip(1024)
        for ((name, body) in files) z.add(name, body)
        return z.finish()
    }

    @Test
    fun `an FB2 in a ZIP converts and an unknown ZIP is not ours`() {
        val c = convert(zip("alice.fb2" to fb2().encodeToByteArray()), "alice.fb2.zip")
        assertEquals("Alice's Adventures in Wonderland", c.metadata.title)
        assertEquals(MobiFailure.NotMobi, refusal(zip("page1.jpg" to byteArrayOf(1, 2, 3)), "comic.zip"))
        assertEquals(MobiFailure.Corrupt, refusal(zip("x.fb2" to "not a book".encodeToByteArray()), "x.zip"))
        assertEquals(MobiFailure.Corrupt, refusal(ByteArray(40) { if (it < 4) "PK\u0003\u0004"[it].code.toByte() else 0 }, "cut.zip"))
    }

    @Test
    fun `a ZIP that is no FB2 DOCX EPUB or comic says it holds no book`() {
        assertEquals("NoBookInZip", refusal(zip("readme.md" to "words".encodeToByteArray(), "data.csv" to "a,b".encodeToByteArray()), "stuff.zip").name)
    }

    @Test
    fun `an EPUB or a comic that happens to hold an fb2 entry is not converted`() {
        val epub = zip("mimetype" to "application/epub+zip".encodeToByteArray(), "OEBPS/old.fb2" to fb2().encodeToByteArray())
        assertEquals(MobiFailure.NotMobi, refusal(epub, "book.epub"))
        val comic = zip("1.jpg" to byteArrayOf(1), "2.jpg" to byteArrayOf(2), "3.png" to byteArrayOf(3), "extra/note.fb2" to fb2().encodeToByteArray())
        assertEquals(MobiFailure.NotMobi, refusal(comic, "comic.zip"))
    }

    @Test
    fun `an EPUB without a mimetype entry and a comic with system junk and an FB2 behind a mac fork are told apart`() {
        val epub = zip("META-INF/container.xml" to "<container/>".encodeToByteArray(), "OEBPS/old.fb2" to fb2().encodeToByteArray())
        assertEquals(MobiFailure.NotMobi, refusal(epub, "book.zip"))
        val comic = zip(
            "1.jpg" to byteArrayOf(1), "2.jpg" to byteArrayOf(2),
            "__MACOSX/._1.jpg" to byteArrayOf(0), "__MACOSX/._2.jpg" to byteArrayOf(0), ".DS_Store" to byteArrayOf(0),
            "Thumbs.db" to byteArrayOf(0), "ComicInfo.xml" to "<ComicInfo/>".encodeToByteArray(),
        )
        assertEquals(MobiFailure.NotMobi, refusal(comic, "comic.zip"))
        val fb2zip = zip("__MACOSX/._alice.fb2" to byteArrayOf(0, 5, 22), "alice.fb2" to fb2().encodeToByteArray())
        assertEquals("Alice's Adventures in Wonderland", convert(fb2zip, "alice.fb2.zip").metadata.title)
    }

    // ---- what makes a file FB2: the root element, not a mention

    @Test
    fun `a text or HTML file that mentions FictionBook is still text or HTML`() {
        val txt = "The FB2 format starts every file with <FictionBook xmlns=\"...\"> and then a description.\nSecond line of the notes.\n"
        assertEquals(MobiFormat.Text, convert(txt.encodeToByteArray(), "notes.txt").metadata.format)
        val html = "<html><head><title>FB2</title></head><body><p>A file opens with</p><pre>&lt;FictionBook&gt; and <FictionBook> here.</pre></body></html>"
        assertEquals(MobiFormat.Html, convert(html.encodeToByteArray(), "fb2.html").metadata.format)
        assertEquals(MobiFailure.Corrupt, refusal(zip("x.fb2" to "see <FictionBook> in the spec".encodeToByteArray()), "x.zip"))
    }

    @Test
    fun `a FictionBook after a prolog comments and a DOCTYPE is FB2`() {
        val body = fb2().substringAfter("?>")
        val xml = "\uFEFF<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!-- made by a tool: <FictionBook> -->\n<!DOCTYPE x [ <!ENTITY a \"b\"> ]>\n$body"
        assertEquals(MobiFormat.Fb2, convert(xml.encodeToByteArray(), "alice.xml").metadata.format)
    }

    @Test
    fun `a DOCX gives its headings paragraphs and properties`() {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        val document = """<?xml version="1.0"?><w:document $w><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Down the Rabbit-Hole</w:t></w:r></w:p>
            <w:p><w:r><w:t xml:space="preserve">Alice was </w:t></w:r><w:r><w:t>beginning</w:t></w:r><w:r><w:tab/><w:t>to get tired.</w:t></w:r></w:p>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>The Pool of Tears</w:t></w:r></w:p>
            <w:p><w:r><w:t>Curiouser and curiouser!</w:t></w:r></w:p></w:body></w:document>"""
        val core = """<cp:coreProperties xmlns:cp="a" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Alice</dc:title><dc:creator>Lewis Carroll</dc:creator></cp:coreProperties>"""
        val c = convert(zip("word/document.xml" to document.encodeToByteArray(), "docProps/core.xml" to core.encodeToByteArray()), "alice.docx")
        assertEquals(MobiFormat.Docx, c.metadata.format)
        assertEquals("Alice", c.metadata.title)
        assertEquals(listOf("Lewis Carroll"), c.metadata.creators)
        val e = TestEpub(c.epub)
        assertEquals(2, pages(e).size)
        assertContains(e.text("OEBPS/s0001.xhtml"), "<p>Alice was beginning to get tired.</p>")
        assertContains(e.text("OEBPS/nav.xhtml"), ">The Pool of Tears</a>")
    }

    @Test
    fun `Kindle files still go through the Kindle path`() {
        val input = TestBooks.mobi6("<html><body><h1>One</h1><p>Words.</p></body></html>", TestBooks.Packing.None)
        assertTrue(convert(input, "book.mobi").metadata.format == MobiFormat.Mobi6)
        assertEquals(MobiFailure.NotMobi, refusal(input.copyOf(10), "x.dat"))
    }

    // ---- round 4 fixes (QA-BUG-0381 to 0384)

    @Test
    fun `Gutenberg header lines each stand in a paragraph of their own`() {
        val text = "Title: Alice's Adventures in Wonderland\nAuthor: Lewis Carroll\n\nRelease date: June 25, 2008 [eBook #11]\nLanguage: English\n\n" +
            "CHAPTER I.\nDown the Rabbit-Hole\n\n" + "Alice was beginning to get very tired of sitting\nby her sister on the bank, and of having\nnothing to do.\n\n".repeat(3)
        val page = epubOf(text, "alice.txt").let { it.text(pages(it).first()) }
        for (line in listOf("Title: Alice's Adventures in Wonderland", "Author: Lewis Carroll", "Release date: June 25, 2008 [eBook #11]", "Language: English")) {
            assertContains(page, "<p>${line.replace("&", "&amp;")}</p>")
        }
    }

    private fun koi8r(s: String) = ByteArray(s.length) { i ->
        val c = s[i]
        val lower = "юабцдефгхийклмнопярстужвьызшэщчъ".indexOf(c)
        val upper = "ЮАБЦДЕФГХИЙКЛМНОПЯРСТУЖВЬЫЗШЭЩЧЪ".indexOf(c)
        when {
            c.code < 0x80 -> c.code
            c == 'ё' -> 0xA3
            c == 'Ё' -> 0xB3
            lower >= 0 -> 0xC0 + lower
            upper >= 0 -> 0xE0 + upper
            else -> error("no KOI8-R byte for $c")
        }.toByte()
    }

    @Test
    fun `KOI8-R Russian text is read as KOI8-R`() {
        val russian = "Глава 1\n\nАлиса начинала уже сильно уставать сидеть с сестрой на берегу. Ёжик пришёл домой.\n"
        assertContains(allText(epubOf(koi8r(russian), "alice.txt")), "Алиса начинала уже сильно уставать сидеть с сестрой на берегу. Ёжик пришёл домой.")
    }

    private fun cp1250(s: String): ByteArray {
        val high = "ŚŤŹśťźĄŁŻąłżĆĘŃÓćęńóČĚŘŮŠŽĎŇčěřůšžďňŐŰőű"
        val bytes = intArrayOf(
            0x8C, 0x8D, 0x8F, 0x9C, 0x9D, 0x9F, 0xA5, 0xA3, 0xAF, 0xB9, 0xB3, 0xBF, 0xC6, 0xCA, 0xD1, 0xD3, 0xE6, 0xEA, 0xF1, 0xF3,
            0xC8, 0xCC, 0xD8, 0xD9, 0x8A, 0x8E, 0xCF, 0xD2, 0xE8, 0xEC, 0xF8, 0xF9, 0x9A, 0x9E, 0xEF, 0xF2, 0xD5, 0xDB, 0xF5, 0xFB,
        )
        val west = mapOf('á' to 0xE1, 'é' to 0xE9, 'í' to 0xED, 'ú' to 0xFA, 'ý' to 0xFD, 'ö' to 0xF6, 'ü' to 0xFC, 'Á' to 0xC1, 'É' to 0xC9, 'Í' to 0xCD)
        return ByteArray(s.length) { i ->
            val c = s[i]
            when {
                c.code < 0x80 -> c.code
                c in west -> west.getValue(c)
                else -> bytes[high.indexOf(c).also { check(it >= 0) { "no byte for $c" } }]
            }.toByte()
        }
    }

    @Test
    fun `Windows-1250 Polish Czech and Hungarian text keeps its letters`() {
        val texts = listOf(
            "Litwo! Ojczyzno moja! ty jesteś jak zdrowie; ile cię trzeba cenić, ten tylko się dowie, kto cię stracił. Żółć, gęślą jaźń.",
            "Příliš žluťoučký kůň úpěl ďábelské ódy. Šíleně žluťoučký kůň.",
            "Árvíztűrő tükörfúrógép. Ő és Ű betűk, őszi műsor.",
        )
        for (t in texts) assertContains(allText(epubOf(cp1250("Chapter 1\n\n$t\n"), "x.txt")), t)
    }

    @Test
    fun `a TXT over the text size cap is refused as too large`() {
        // 33 MiB: past the cap, so nothing is decoded or held a second time.
        val big = ByteArray(33 shl 20) { if (it % 80 == 79) '\n'.code.toByte() else 'a'.code.toByte() }
        assertEquals(MobiFailure.TooLarge, refusal(big, "big.txt"))
    }

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 13, 1, 2, 3)

    @Test
    fun `a DOCX keeps its tables and its pictures`() {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
            "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
        val document = """<?xml version="1.0"?><w:document $w><w:body>
            <w:p><w:r><w:t>Before the table &amp; picture.</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Name</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Size</w:t></w:r></w:p></w:tc></w:tr>
            <w:tr><w:tc><w:p><w:r><w:t>Alice</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Small</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            <w:p><w:r><w:drawing><a:blip r:embed="rId5"/></w:drawing></w:r></w:p>
            <w:p><w:r><w:drawing><a:blip r:embed="rId6"/></w:drawing></w:r></w:p>
            <w:p><w:r><w:t>After.</w:t></w:r></w:p></w:body></w:document>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId5" Type="x/image" Target="media/image1.png"/><Relationship Id="rId6" Type="x/image" Target="media/image2.emf"/></Relationships>"""
        val c = convert(
            zip("word/document.xml" to document.encodeToByteArray(), "word/_rels/document.xml.rels" to rels.encodeToByteArray(),
                "word/media/image1.png" to png, "word/media/image2.emf" to byteArrayOf(1, 0, 0, 0, 9, 9, 9, 9, 9, 9)),
            "alice.docx",
        )
        val e = TestEpub(c.epub)
        val page = e.text("OEBPS/s0001.xhtml")
        assertContains(page, "<table><tr><td><p>Name</p></td><td><p>Size</p></td></tr><tr><td><p>Alice</p></td><td><p>Small</p></td></tr></table>")
        assertContains(page, "<p><img src=\"res/r00000.png\" alt=\"\"/></p>")
        assertContains(page, "After.")
        assertTrue(e.entries.any { it.name == "OEBPS/res/r00000.png" })
        assertFalse("image2" in page || "emf" in page, page) // a format no reader shows is left out
    }

    private fun cp1252(s: String) = ByteArray(s.length) { i ->
        val c = s[i]
        val b = when (c) { 'œ' -> 0x9C; 'Œ' -> 0x8C; 'Ÿ' -> 0x9F; 'ž' -> 0x9E; 'š' -> 0x9A; '€' -> 0x80; '’' -> 0x92; '“' -> 0x93; '”' -> 0x94; else -> c.code }
        check(b < 256) { "no 1252 byte for $c" }
        b.toByte()
    }

    @Test
    fun `Windows-1252 French German Spanish and Scandinavian text stays Western`() {
        val texts = listOf(
            "Le cœur de ma sœur est une œuvre. Œdipe et l’œil, le bœuf, cœur, œuvres, sœurs: où l’été était fêté à Noël.",
            "Cœur. Sœur.",
            "Die Größe der Äpfel, Müller und Möbel überraschte: Straße, Fußball, Mädchen, schön, für, über, 5 m³ Wasser und 2 m³ Sand.",
            "El niño comió piñata en España; ¿cómo estás? ¡Qué canción! Mañana será otro día, señor.",
            "Blåbærsyltetøy på øya; sjøen er kald, æbler og øl, Håkon spiser grøt, Åse og Ærlig går på tur.",
            "Œuvre œuvre cœur sœur œil bœuf ".repeat(300),
            "Kafé Åse Ærø Øl ".repeat(500),
        )
        for ((n, t) in texts.withIndex()) {
            assertFalse(looksLikeCp1250(cp1252(t)), "text $n")
            // A long text is cut into paragraphs of at most 20,000 characters: its start and its last letters are what is checked.
            val page = allText(epubOf(cp1252("Chapter 1\n\n$t\n"), "x.txt"))
            assertContains(page, t.trim().take(150), message = "text $n")
            assertContains(page, t.trim().takeLast(20), message = "text $n end")
        }
    }

    @Test
    fun `Windows-1251 capitals and short lines are not taken for KOI8-R`() {
        fun win(s: String) = ByteArray(s.length) { i ->
            val c = s[i]
            when { c.code < 0x80 -> c.code; c == 'Ё' -> 0xA8; c == 'ё' -> 0xB8; else -> c.code - 0x410 + 0xC0 }.toByte()
        }
        val lines = listOf("ГЛАВА ПЕРВАЯ. АЛИСА НАЧИНАЛА УЖЕ СИЛЬНО УСТАВАТЬ", "Привет", "ВВЕДЕНИЕ", "Алиса", "Часть вторая", "ГЛАВА II. ОЗЕРО СЛЁЗ")
        for (line in lines) {
            assertFalse(looksLikeKoi8r(win(line)), line)
            assertContains(allText(epubOf(win("Глава 1\n\n$line\n"), "x.txt")), line, message = line)
        }
        assertTrue(looksLikeKoi8r(koi8r("ГЛАВА ПЕРВАЯ. АЛИСА НАЧИНАЛА УЖЕ СИЛЬНО УСТАВАТЬ")))
    }

    @Test
    fun `short Windows-1250 text with no l-stroke or a-ogonek is still Windows-1250`() {
        val texts = listOf(
            "Żeby się nie zgubić, wejdź na ścieżkę. Dźwięk się niesie, więc nie zwlekaj, ćmy śpimy.",
            "Řeka teče kolem města, žena šla domů.",
        )
        for (t in texts) assertContains(allText(epubOf(cp1250("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
    }

    @Test
    fun `short lowercase KOI8-R with no capitals is KOI8-R`() {
        for (line in listOf("мама мыла раму", "не знаю")) {
            assertTrue(looksLikeKoi8r(koi8r(line)), line)
            assertContains(allText(epubOf(koi8r("1\n\n$line\n"), "x.txt")), line, message = line)
        }
    }

    @Test
    fun `a TXT with no title field is titled by its first line`() {
        val c = convert("Overseer Test\n\nSome words in a paragraph.\nMore words.\n".encodeToByteArray(), "Overseer-Test.txt")
        assertEquals("Overseer Test", c.metadata.title)
    }

    @Test
    fun `a TXT whose first line is no title keeps the file name`() {
        for (text in listOf(
            "Alice was beginning to get very tired.\n\nMore.",
            "CHAPTER I.\n\nDown the rabbit hole.",
            "A first line\nwith its text straight after it.\n\nMore.",
            "x".repeat(120) + "\n\nMore.",
        )) assertEquals("my-file", convert(text.encodeToByteArray(), "my-file.txt").metadata.title, text.take(20))
    }

    private fun docx(title: String?, vararg paragraphs: Pair<String?, String>): ByteArray {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        val body = paragraphs.joinToString("") { (style, text) ->
            val pr = style?.let { "<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>" }.orEmpty()
            "<w:p>$pr<w:r><w:t>$text</w:t></w:r></w:p>"
        }
        val document = "<?xml version=\"1.0\"?><w:document $w><w:body>$body</w:body></w:document>"
        val core = "<cp:coreProperties xmlns:cp=\"a\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" + (title?.let { "<dc:title>$it</dc:title>" } ?: "<dc:title></dc:title>") + "</cp:coreProperties>"
        return zip("word/document.xml" to document.encodeToByteArray(), "docProps/core.xml" to core.encodeToByteArray())
    }

    @Test
    fun `a DOCX with no title property is titled by its first heading`() {
        val c = convert(docx(null, "Title" to "Overseer Test", null to "Some words."), "Overseer-Test.docx")
        assertEquals("Overseer Test", c.metadata.title)
    }

    @Test
    fun `a DOCX with no title property and no heading keeps the file name`() {
        assertEquals("my-file", convert(docx(null, null to "Some words."), "my-file.docx").metadata.title)
    }

    @Test
    fun `a DOCX title property wins over its first heading`() {
        assertEquals("Alice", convert(docx("Alice", "Heading1" to "Down the Rabbit-Hole"), "x.docx").metadata.title)
    }

    @Test
    fun `a DOCX with no title property does not take a chapter heading as its title`() {
        for (h in listOf("Chapter 1", "Prologue", "IV", "Chapter One: The Door")) {
            assertEquals("my-file", convert(docx(null, "Heading1" to h, null to "Some words."), "my-file.docx").metadata.title, h)
        }
    }

    @Test
    fun `short French Danish Norwegian and Portuguese text in Windows-1252 stays Western`() {
        val texts = listOf(
            "être forêt œuvre",
            "hænder mælk kærlighed",
            "søster brød",
            "søster brød og æbler, øl og røde bær, grøn skøn",
            "não está pronúncia coração, você é mãe, avô, avó, põe, mês, pé, só, também, irmã",
            "ação, informação, estação, são, mão, pão, côr, dêem, três, até",
        )
        for ((n, t) in texts.withIndex()) {
            assertFalse(looksLikeCp1250(cp1252(t)), "text $n")
            assertContains(allText(epubOf(cp1252("Chapter 1\n\n$t\n"), "x.txt")), t, message = "text $n")
        }
    }

    @Test
    fun `Slovenian text in Windows-1250 is read as Windows-1250`() {
        val t = "Čez šumo že šla je žena, čeprav šele čez čas, žal."
        assertTrue(looksLikeCp1250(cp1250(t)))
        assertContains(allText(epubOf(cp1250("Chapter 1\n\n$t\n"), "x.txt")), t)
    }

    // ISO-8859-2 from 0xA0, written out here on its own: the test must not share the table it checks.
    private fun iso2(s: String): ByteArray {
        val upper = "\u00A0Ą˘Ł¤ĽŚ§¨ŠŞŤŹ\u00ADŽŻ°ą˛ł´ľśˇ¸šşťź˝žż" +
            "ŔÁÂĂÄĹĆÇČÉĘËĚÍÎĎĐŃŇÓÔŐÖ×ŘŮÚŰÜÝŢßŕáâăäĺćçčéęëěíîďđńňóôőö÷řůúűüýţ˙"
        return ByteArray(s.length) { i ->
            val c = s[i]
            (if (c.code < 0x80) c.code else 0xA0 + upper.indexOf(c).also { check(it >= 0) { "no byte for $c" } }).toByte()
        }
    }

    @Test
    fun `ISO-8859-2 Slovenian text keeps its letters`() {
        val texts = listOf(
            "Čez šumo že šla je žena, čeprav šele čez čas, žal. Šmarna gora, Škofja Loka, Žiri.",
            "Žabe skačejo čez šolo.",
            "Šola je že čez cesto.",
        )
        for (t in texts) assertContains(allText(epubOf(iso2("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
    }

    @Test
    fun `ISO-8859-2 Polish and Czech text keeps its letters`() {
        val texts = listOf(
            "Litwo! Ojczyzno moja! ty jesteś jak zdrowie; ile cię trzeba cenić, ten tylko się dowie, kto cię stracił. Żółć, gęślą jaźń.",
            "Mały łoś ściął żółtą łąkę.",
            "Příliš žluťoučký kůň úpěl ďábelské ódy. Šíleně žluťoučký kůň.",
            "Řeka teče kolem města, žena šla domů.",
            "Ať žije šťastný život, žluťoučký kůň ďábelsky řádí.",
        )
        for (t in texts) assertContains(allText(epubOf(iso2("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
    }

    @Test
    fun `a declared ISO-8859-2 encoding is honoured`() {
        val t = "Čez šumo že šla je žena."
        val xml = "<?xml version=\"1.0\" encoding=\"iso-8859-2\"?><r>".encodeToByteArray() + iso2(t) + "</r>".encodeToByteArray()
        assertContains(decodeXmlBytes(xml), t)
    }

    @Test
    fun `Windows-1250 Polish with no l-stroke or a-ogonek but ś ź ć ę is Windows-1250`() {
        val texts = listOf(
            "Świeże źródło śpiewa, dźwięk się niesie, a ćmy śpią.",
            "Gdzie jest ścieżka? Źle się czuję, ćwiczę więcej.",
        )
        for (t in texts) assertContains(allText(epubOf(cp1250("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
    }

    @Test
    fun `Windows-1250 Polish with ą ł ż but no ś or ź stays Windows-1250 and not ISO-8859-2`() {
        val texts = listOf(
            "Mały łosoś żółtą łąkę kąpał.",
            "Są ważne łóżka, ale żaden gąszcz nie zgasł.",
        )
        for (t in texts) assertContains(allText(epubOf(cp1250("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
    }

    @Test
    fun `UTF-8 and UTF-16 Slovenian text and Western fractions are untouched`() {
        val t = "Čez šumo že šla je žena, čeprav šele čez čas, žal."
        assertContains(allText(epubOf("Chapter 1\n\n$t\n", "x.txt")), t)
        val u16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Chapter 1\n\n$t\n".flatMap { listOf((it.code and 255).toByte(), (it.code shr 8).toByte()) }
        assertContains(allText(epubOf(u16, "x.txt")), t)
        val west = "Add 1¼ cups flour and 3¾ cups milk, then 2½ eggs."
        assertContains(allText(epubOf(cp1252("Chapter 1\n\n$west\n"), "x.txt")), west)
    }

    @Test
    fun `Windows-1252 signs next to spaces and digits are not ISO-8859-2 letters`() {
        val texts = listOf(
            "½ cup ¾ cup ¼ ® ©",
            "x ± y, ± z ® Ça",
            "¼ tsp salt, ¾ tsp sugar ¼ ¾",
            "± 2 and ± 3 ® ¶",
            "© 2020 Foo ® Bar ¶ 3",
        )
        for (t in texts) {
            assertFalse(looksLikeIso88592(cp1252(t)), t)
            assertContains(allText(epubOf(cp1252("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
        }
    }

    @Test
    fun `an HTML book that declares ISO-8859-2 keeps its letters`() {
        val t = "Šola je šla." // only š: nothing in the bytes says Latin-2, so only the declaration can
        for (meta in listOf("<meta charset=\"iso-8859-2\">", "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=ISO-8859-2\">")) {
            val html = "<html><head>$meta<title>T</title></head><body><p>".encodeToByteArray() + iso2(t) + "</p></body></html>".encodeToByteArray()
            assertContains(allText(epubOf(html, "x.html")), t, message = meta)
        }
    }

    @Test
    fun `HTML that declares a single-byte charset but holds valid UTF-8 is read as UTF-8`() {
        for ((charset, t) in listOf("iso-8859-1" to "café", "windows-1252" to "café", "iso-8859-2" to "Šola je šla.", "windows-1250" to "Šola je šla.")) {
            val html = "<html><head><meta charset=\"$charset\"><title>T</title></head><body><p>$t</p></body></html>"
            assertContains(allText(epubOf(html, "x.html")), t, message = charset)
        }
    }

    @Test
    fun `a charset inside an HTML comment or script is not the declaration`() {
        val t = "Šola je šla."
        val tail = "<title>T</title></head><body><p>".encodeToByteArray() + iso2(t) + "</p></body></html>".encodeToByteArray()
        val ignored = listOf("<!-- charset=windows-1251 -->", "<script>var s = \"charset=koi8-r\";</script>")
        for (noise in ignored) {
            val html = "<html><head>$noise<meta charset=\"iso-8859-2\">".encodeToByteArray() + tail
            assertContains(allText(epubOf(html, "x.html")), t, message = noise)
        }
        assertEquals(null, htmlCharset("<html><!-- charset=utf-8 --></html>".encodeToByteArray()))
        assertEquals("ISO-8859-2", htmlCharset("<html><head><META CONTENT='text/html; charset=ISO-8859-2' HTTP-EQUIV=x>".encodeToByteArray()))
    }

    @Test
    fun `HTML declaring a Western charset but holding Windows-1250 Polish is read as Polish`() {
        val t = "Książka jest bardzo dobra, łączy ludzi."
        for (charset in listOf("iso-8859-1", "windows-1252", "latin1", "us-ascii")) {
            val html = "<html><head><meta charset=\"$charset\"><title>T</title></head><body><p>".encodeToByteArray() + cp1250(t) + "</p></body></html>".encodeToByteArray()
            assertContains(allText(epubOf(html, "x.html")), t, message = charset)
        }
    }

    @Test
    fun `HTML declaring iso-8859-1 with real Latin-1 French stays French`() {
        val t = "Il était déjà là, à côté."
        val html = "<html><head><meta charset=\"iso-8859-1\"><title>T</title></head><body><p>".encodeToByteArray() + cp1252(t) + "</p></body></html>".encodeToByteArray()
        assertContains(allText(epubOf(html, "x.html")), t)
    }

    @Test
    fun `an xhtml XML declaration and a charset after a quoted greater-than sign are read`() {
        assertEquals("windows-1250", htmlCharset("<?xml version=\"1.0\" encoding=\"windows-1250\"?><html>".encodeToByteArray()))
        assertEquals(null, htmlCharset("<?xml version=\"1.0\" encoding=\"windows-1252\"?><html>".encodeToByteArray()))
        assertEquals("iso-8859-2", htmlCharset("<html><head><meta name=\"a>b\" charset=\"iso-8859-2\">".encodeToByteArray()))
        val t = "Šola je šla."
        val html = "<?xml version=\"1.0\" encoding=\"iso-8859-2\"?><html><head><title>T</title></head><body><p>".encodeToByteArray() + iso2(t) + "</p></body></html>".encodeToByteArray()
        assertContains(allText(epubOf(html, "x.xhtml")), t)
    }

    @Test
    fun `a charset only inside a script is not a declaration`() {
        assertEquals(null, htmlCharset("<html><head><script>document.write('<meta charset=koi8-r>')</script></head>".encodeToByteArray()))
        assertEquals("iso-8859-2", htmlCharset("<html><head><script>x</script><meta charset=iso-8859-2>".encodeToByteArray()))
    }

    @Test
    fun `a Windows-1250 Polish sample with a trademark sign is not taken for ISO-8859-2`() {
        val bytes = cp1250("Chapter 1\n\nKsiążka jest bardzo dobra. Brand") + 0xAE.toByte() + cp1250(" łączy ludzi.\n")
        assertFalse(looksLikeIso88592(bytes))
        assertContains(allText(epubOf(bytes, "x.txt")), "Książka jest bardzo dobra. Brand\u00AE łączy ludzi.")
    }

    // Windows-1250 from 0xA0 on, written out here on its own (ľ Ľ ô ä are not in the shared cp1250 helper).
    private fun win1250Full(s: String): ByteArray {
        val upper = "\u00A0ˇ˘Ł¤Ą¦§¨©Ş«¬\u00AD®Ż°±˛ł´µ¶·¸ąş»Ľ˝ľż" +
            "ŔÁÂĂÄĹĆÇČÉĘËĚÍÎĎĐŃŇÓÔŐÖ×ŘŮÚŰÜÝŢßŕáâăäĺćçčéęëěíîďđńňóôőö÷řůúűüýţ˙"
        return ByteArray(s.length) { i ->
            val c = s[i]
            (if (c.code < 0x80) c.code else 0xA0 + upper.indexOf(c).also { check(it >= 0) { "no byte for $c" } }).toByte()
        }
    }

    @Test
    fun `a pair of ISO-8859-2 letters touching each other is read as ISO-8859-2`() {
        assertTrue(looksLikeIso88592(iso2("šž")))
        assertContains(decodeDocument(iso2("šž")), "šž")
    }

    @Test
    fun `all-caps ISO-8859-2 Polish with only A-ogonek L-stroke and Z-acute is read as ISO-8859-2`() {
        val t = "ŁĄKA ŁAŹNIA ŹLE"
        assertTrue(looksLikeIso88592(iso2(t)))
        assertContains(allText(epubOf(iso2("Chapter 1\n\n$t\n"), "x.txt")), t)
    }

    @Test
    fun `Windows-1252 inverted marks and pound signs are not ISO-8859-2 letters`() {
        val texts = listOf("¡Hola! ¿Qué tal? Cuesta £5 y £10.", "¡Ayuda! ¡Vamos! £20 ¬ a b")
        for (t in texts) {
            assertFalse(looksLikeIso88592(cp1252(t)), t)
            assertContains(allText(epubOf(cp1252("Chapter 1\n\n$t\n"), "x.txt")), t, message = t)
        }
    }

    @Test
    fun `long ISO-8859-2 Czech text with few z-caron and s-caron is read as ISO-8859-2`() {
        val t = "Mnoho lidí řeklo, že děti věčně řádí, čtyři děvčata přijdou, řízek měl řadu věcí, někdo řekl něco, žena přišla, čeledín řídil řeku, bída řídká, dědeček řekl, žárlivý řízek"
        assertTrue(looksLikeIso88592(iso2(t)))
        assertContains(allText(epubOf(iso2("Chapter 1\n\n$t\n"), "x.txt")), t)
    }

    @Test
    fun `Slovak Windows-1250 with several l-caron and no s-caron z-caron or t-caron stays Windows-1250`() {
        val t = "Ľudia ľahko ľúbia, ôsmy deň a krásny ľud hľadá ľahký spôsob, ľúto."
        assertFalse(looksLikeIso88592(win1250Full(t)))
        assertContains(allText(epubOf(win1250Full("Chapter 1\n\n$t\n"), "x.txt")), t)
    }

    @Test
    fun `short ISO-8859-2 Polish with l-stroke and z-dot but no a-ogonek s-acute or z-acute is Polish`() {
        val t = "Już może być też"
        assertContains(allText(epubOf(iso2("Chapter 1\n\n$t\n"), "x.txt")), t)
        val es = "¿Cómo estás? ¿Qué pasa aquí? Sí, claro."
        assertContains(allText(epubOf(cp1252("Chapter 1\n\n$es\n"), "x.txt")), es)
    }

    private fun assertWestern(t: String) {
        assertFalse(looksLikeIso88592(cp1252(t)), "latin2: $t")
        assertFalse(looksLikeCp1250(cp1252(t)), "1250: $t")
        assertEquals(t, decodeDocument(cp1252(t)), t)
    }

    @Test
    fun `French text with footnote marks and one pilcrow stays Windows-1252`() {
        val t = "Le général était fâché, l'été dernier, après la fête, où l'élève étudia les idées reçues, très élégantes, d'été en été. Voir Dieu¹ et le roi³ puis la fin¶ des idées."
        assertWestern(t)
        assertContains(allText(epubOf(cp1252("Chapter 1\n\n$t\n"), "x.txt")), t)
    }

    @Test
    fun `a lone pair of Latin-1 signs is not a pair of Latin-2 letters`() {
        for (t in listOf("¼¾", "¹³", "±¹", "¶¶", " ¼¾ ", "Voir ¹³ et ±¹ puis ¶¶ ici")) assertWestern(t)
    }

    @Test
    fun `a Latin-1 negation sign pound sign or inverted mark between letters stays Windows-1252`() {
        for (t in listOf("a¬b c¬d", "a¡b £x c¬d", "a¡b £x c¬d e¬f")) assertWestern(t)
    }

    @Test
    fun `a Windows-1252 inverted question mark after a letter twice is not Polish`() {
        assertWestern("a¿b c¿d")
    }

    @Test
    fun `German and French text with a-umlaut or o-circumflex next to quarter signs stays Windows-1252`() {
        for (t in listOf("Mädchen ä¼¾ ä¼¾ ô¼¾", "Der Käse kostet 3¼ und 4¾, Mädchen häufig ä¼¾.", "Le côté ô¼¾ du pôle ô¼¾ ô¼¾")) assertWestern(t)
    }
}
