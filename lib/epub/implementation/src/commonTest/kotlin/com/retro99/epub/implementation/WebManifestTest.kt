package com.retro99.epub.implementation

import com.retro99.epub.implementation.check.ByteArraySource
import com.retro99.epub.implementation.check.TestEntry
import com.retro99.epub.implementation.check.TestZip
import com.retro99.epub.implementation.zip.ZipArchive
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The web reader's manifest (book-import.mjs keeps it): what changed from the JS copy, and what must not. */
class WebManifestTest {

    private fun opf(version: String, metadata: String, manifest: String, spine: String, spineAttributes: String = "") = """
        <package xmlns="http://www.idpf.org/2007/opf" version="$version" unique-identifier="uid">
          <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">$metadata</metadata>
          <manifest>$manifest</manifest>
          <spine$spineAttributes>$spine</spine>
        </package>
    """.trimIndent()

    private suspend fun manifest(opf: String, vararg extra: TestEntry): JsonObject {
        val bytes = TestZip.build(
            listOf(
                TestEntry("mimetype", "application/epub+zip"),
                TestEntry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>"""),
                TestEntry("OEBPS/content.opf", opf),
            ) + extra,
        )
        return ZipArchive.open(ByteArraySource(bytes)).use { archive ->
            WebManifest.read(archive) { text -> text.removeSuffix("s").toDoubleOrNull() }
        }["manifest"]!!.jsonObject
    }

    private val chapter = """<item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>"""
    private fun JsonObject.metadata(key: String) = this["metadata"]!!.jsonObject[key]?.jsonPrimitive?.content

    @Test
    fun `an EPUB 2 fixed by Apple's display options is fixed layout`() = runTest {
        val options = """<display_options><platform name="*"><option name="fixed-layout">true</option></platform></display_options>"""
        val book = manifest(
            opf("2.0", "<dc:title>Pictures</dc:title>", chapter, """<itemref idref="c1"/>"""),
            TestEntry("META-INF/com.apple.ibooks.display-options.xml", options),
        )
        assertEquals("fixed", book.metadata("layout"))
    }

    @Test
    fun `an EPUB 3 with rendition layout pre-paginated is fixed with its spread and direction and page sides`() = runTest {
        val book = manifest(
            opf(
                "3.0",
                """<meta property="rendition:layout">pre-paginated</meta><meta property="rendition:spread">portrait</meta>""",
                chapter,
                """<itemref idref="c1" properties="rendition:page-spread-right"/>""",
                """ page-progression-direction="rtl"""",
            ),
        )
        assertEquals("fixed", book.metadata("layout"))
        assertEquals("both", book.metadata("spread"))
        assertEquals("rtl", book.metadata("readingProgression"))
        assertEquals("right", book["readingOrder"]!!.jsonArray[0].jsonObject["properties"]!!.jsonObject["page"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a reflowable book has no layout and no page sides`() = runTest {
        val book = manifest(opf("3.0", "", chapter, """<itemref idref="c1" properties="page-spread-left"/>""", """ page-progression-direction="rtl""""))
        assertNull(book.metadata("layout"))
        assertNull(book.metadata("readingProgression"))
        assertNull(book["readingOrder"]!!.jsonArray[0].jsonObject["properties"])
    }

    @Test
    fun `the title is the one whose title-type is main`() = runTest {
        val metadata = """<dc:title id="t1">Collected Works</dc:title><meta refines="#t1" property="title-type">collection</meta>
            <dc:title id="t2">Main Title</dc:title><meta refines="#t2" property="title-type">main</meta>"""
        assertEquals("Main Title", manifest(opf("3.0", metadata, chapter, """<itemref idref="c1"/>""")).metadata("title"))
    }

    @Test
    fun `with no main title the first title that has text is taken`() = runTest {
        val metadata = """<dc:title> </dc:title><dc:title> Second </dc:title>"""
        assertEquals("Second", manifest(opf("2.0", metadata, chapter, """<itemref idref="c1"/>""")).metadata("title"))
    }

    @Test
    fun `a book with no title is Untitled`() = runTest {
        assertEquals("Untitled", manifest(opf("2.0", "", chapter, """<itemref idref="c1"/>""")).metadata("title"))
    }

    @Test
    fun `the author is the first creator or contributor whose role is aut as Readium picks`() = runTest {
        val epub3 = """<dc:contributor id="c1">Real Author</dc:contributor><meta refines="#c1" property="role">aut</meta>
            <dc:creator>Second Creator</dc:creator>"""
        assertEquals("Real Author", manifest(opf("3.0", epub3, chapter, """<itemref idref="c1"/>""")).metadata("author"))
        val epub2 = """<dc:contributor opf:role="edt">An Editor</dc:contributor><dc:contributor opf:role="aut">Author</dc:contributor>"""
        assertEquals("Author", manifest(opf("2.0", epub2, chapter, """<itemref idref="c1"/>""")).metadata("author"))
    }

    @Test
    fun `every creator is an author whatever its role`() = runTest {
        val metadata = """<dc:creator opf:role="trl">A Translator</dc:creator><dc:creator>The Author</dc:creator>"""
        assertEquals("A Translator", manifest(opf("2.0", metadata, chapter, """<itemref idref="c1"/>""")).metadata("author"))
    }

    @Test
    fun `the media duration is carried in seconds`() = runTest {
        val book = manifest(opf("3.0", """<meta property="media:duration">90.5s</meta>""", chapter, """<itemref idref="c1"/>"""))
        assertEquals("90.5", book.metadata("duration"))
        assertNull(manifest(opf("3.0", "", chapter, """<itemref idref="c1"/>""")).metadata("duration"))
    }

    @Test
    fun `identifier and date and language as the import has read them`() = runTest {
        val metadata = """<dc:identifier id="other">first</dc:identifier><dc:identifier id="uid"> urn:isbn:9780000000000 </dc:identifier>
            <dc:date opf:event="modification">2020-01-01</dc:date><dc:date opf:event="publication">1813-01</dc:date>"""
        val book = manifest(opf("2.0", metadata, chapter, """<itemref idref="c1"/>"""))
        assertEquals("urn:isbn:9780000000000", book.metadata("identifier"))
        assertEquals("1813-01-01T00:00:00Z", book.metadata("published"))
        assertEquals("en", book.metadata("language"))
    }

    @Test
    fun `published dates and times print as the phones store them`() = runTest {
        fun published(date: String) = PackageMetadata.parse(opf("3.0", "<dc:date>$date</dc:date>", "", "")).published
        assertEquals("1813-01-28T00:00:00Z", published("1813-01-28"))
        assertEquals("2011-09-01T08:00:00Z", published("2011-09-01T10:00:00+02:00"))
        assertEquals("2014-06-01T00:00:00Z", published("2014-06-01T00:00:00Z"))
        assertEquals("2014-06-01T00:00:00Z", published("2014-06-01T00:00:00"))
        assertNull(published("not a date"))
        assertNull(published("2011-13"))
    }

    @Test
    fun `a linear no item and the cover stay resources and the reading order skips them`() = runTest {
        val items = """<item id="cover" href="cover.jpg" media-type="image/jpeg"/>
            <item id="title" href="title page.xhtml" media-type="application/xhtml+xml"/>$chapter"""
        val book = manifest(opf("2.0", """<meta name="cover" content="cover"/>""", items, """<itemref idref="title" linear="no"/><itemref idref="c1"/>"""))
        assertEquals(listOf("OEBPS/c1.xhtml"), book["readingOrder"]!!.jsonArray.map { it.jsonObject["href"]!!.jsonPrimitive.content })
        val resources = book["resources"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("OEBPS/cover.jpg", "OEBPS/title%20page.xhtml"), resources.map { it["href"]!!.jsonPrimitive.content })
        assertEquals("cover", resources[0]["rel"]!!.jsonPrimitive.content)
        assertNull(resources[1]["rel"])
    }

    @Test
    fun `the nav toc is nested and an entry with no link is left out with its children`() = runTest {
        val nav = """<html xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="landmarks"><ol><li><a href="x.xhtml">No</a></li></ol></nav>
            <nav epub:type="toc"><ol><li><a href="c1.xhtml#top">  One
              </a><ol><li><a href="c1.xhtml#a b">Part</a></li></ol></li><li><span>Heading</span><ol><li><a href="c1.xhtml">Gone</a></li></ol></li>
            <li><a href="c1.xhtml">Empty</a><ol></ol></li></ol></nav></body></html>"""
        val items = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$chapter"""
        val toc = manifest(opf("3.0", "", items, """<itemref idref="c1"/>"""), TestEntry("OEBPS/nav.xhtml", nav))["toc"]!!.toString()
        assertEquals(
            """[{"href":"OEBPS/c1.xhtml#top","title":"One","children":[{"href":"OEBPS/c1.xhtml#a%20b","title":"Part"}]},""" +
                """{"href":"OEBPS/c1.xhtml","title":"Empty","children":[]}]""",
            toc,
        )
    }

    @Test
    fun `with no nav toc the NCX is read and every point kept`() = runTest {
        val ncx = """<ncx><navMap><navPoint><navLabel><text> Chapter 1 </text></navLabel><content src="text/c1.xhtml#s1"/>
            <navPoint><navLabel><text>Inside</text></navLabel><content src="text/c2.xhtml"/></navPoint></navPoint>
            <navPoint><content src=""/></navPoint></navMap></ncx>"""
        val items = """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>$chapter"""
        val toc = manifest(opf("2.0", "", items, """<itemref idref="c1"/>"""), TestEntry("OEBPS/toc.ncx", ncx))["toc"]!!.toString()
        assertEquals(
            """[{"href":"OEBPS/text/c1.xhtml#s1","title":"Chapter 1","children":[{"href":"OEBPS/text/c2.xhtml","title":"Inside"}]},""" +
                """{"href":"OEBPS/toc.ncx","title":""}]""",
            toc,
        )
    }

    @Test
    fun `paths are spelled as encodeURIComponent spells each segment`() {
        assertEquals("OEBPS/chapter%20one/%C3%A4(1)!~*'.xhtml", webPath("OEBPS/chapter one/ä(1)!~*'.xhtml"))
        assertEquals("a%2Bb%26c%3F%23.xhtml", webPath("a+b&c?#.xhtml"))
        assertEquals("OEBPS/c%201.xhtml#x%20%C3%A9%22", webLink("OEBPS/nav.xhtml", "c%201.xhtml#x é\""))
        assertEquals("OEBPS/nav.xhtml", webLink("OEBPS/nav.xhtml", "#"))
        assertEquals("c.xhtml", webLink("OEBPS/nav.xhtml", "../c.xhtml#"))
    }
}
