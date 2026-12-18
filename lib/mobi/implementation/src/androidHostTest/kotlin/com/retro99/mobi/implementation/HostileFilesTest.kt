package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiLimits
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test

private const val MINUTE = 60_000L

/**
 * Files made to hurt, on the heap of a test JVM (768 MiB, see build.gradle.kts). These call [convertToEpub], where an
 * OutOfMemoryError fails the test: the guard must act, not the catch of Error in convertMobi.
 * Each has a minute, where the work should take seconds; a quadratic scan would take hours.
 */
class HostileFilesTest {
    private val body = "<html><body>"
    private val full = 63 * 1024 * 1024 // of hostile text, under MAX_TEXT_BYTES

    private fun text(html: String) = TestBooks.mobi6(html, TestBooks.Packing.None)
    private val pagebreak = "<mbp:pagebreak/>"

    /** Three sections of [s] over and over, as one section may not hold all the text a book may. */
    private fun pattern(s: String, prefix: String = body): ByteArray {
        val chunk = s.repeat(full / 3 / s.length)
        return text(prefix + chunk + pagebreak + prefix + chunk + pagebreak + prefix + chunk)
    }

    private fun refused(file: ByteArray, failure: MobiFailure, word: String) {
        val e = assertFailsWith<MobiError> { convertToEpub(file) }
        assertEquals(failure, e.failure, e.message)
        assertContains(e.message.orEmpty(), word)
    }

    /** Converted or refused, either will do: the time limit and the heap are the test. */
    private fun ends(file: ByteArray) {
        try {
            convertToEpub(file)
        } catch (_: MobiError) {
        }
    }

    @Test(timeout = MINUTE)
    fun `tags inside a quote in a bogus comment`() =
        refused(text(body + "<!a=\"" + "<p>".repeat(10_000_000) + "\">"), MobiFailure.TooLarge, "markup")

    @Test(timeout = MINUTE)
    fun `tags in the open`() = refused(text(body + "<p>".repeat(10_000_000)), MobiFailure.TooLarge, "markup")

    @Test(timeout = MINUTE)
    fun `formatting tags the parser searches on every end tag`() =
        refused(text(body + (0 until 8_000).joinToString("") { "<p><b x=$it></p>" } + "</i>".repeat(400_000)),
            MobiFailure.TooLarge, "formatting")

    @Test(timeout = MINUTE)
    fun `a tag name of nearly all the text`() = refused(text(body + "<" + "a".repeat(30 shl 20)), MobiFailure.TooLarge, "work")

    @Test(timeout = MINUTE)
    fun `an end tag name of nearly all the text`() = refused(text(body + "</" + "a".repeat(30 shl 20)), MobiFailure.TooLarge, "work")

    @Test(timeout = MINUTE)
    fun `an attribute name of nearly all the text`() = ends(text(body + "<a " + "b".repeat(30 shl 20)))

    @Test(timeout = MINUTE)
    fun `an attribute value of nearly all the text`() = ends(text(body + "<a b=" + "c".repeat(30 shl 20)))

    @Test(timeout = MINUTE)
    fun `a comment of nearly all the text`() = ends(text("$body<!--" + "c".repeat(30 shl 20)))

    @Test(timeout = MINUTE)
    fun `a doctype of nearly all the text`() = ends(text("<!doctype " + "c".repeat(30 shl 20)))

    // The reading of the markup takes the second quote as closing, the parser takes it as opening.
    @Test(timeout = MINUTE)
    fun `attributes hidden from any reading of the markup`() {
        val attributes = (1..400).joinToString(" ") { "a$it" }
        refused(text(body + "<title><a b=\"</title><p c=\"><z>\" $attributes>".repeat(6000)), MobiFailure.TooLarge, "markup")
    }

    @Test(timeout = MINUTE)
    fun `formatting tags built again in every block`() {
        val open = (1..1000).joinToString("") { "<b x=$it>" }
        refused(text("$body<div>$open</div>" + "<div>x</div>".repeat(500_000)), MobiFailure.TooLarge, "markup")
    }

    // Merged into the first html tag, searching all it has: no node, and quadratic.
    @Test(timeout = MINUTE)
    fun `html tags that pile attributes on the first`() {
        val tags = (0 until 100).joinToString("") { t -> "<html " + (0 until 500).joinToString(" ") { "a${t}x$it" } + ">" }
        refused(text(body + tags), MobiFailure.TooLarge, "html")
    }

    @Test(timeout = MINUTE)
    fun `a megabyte title in two thousand sections stays once a short title`() {
        val exth = listOf(503 to ByteArray(1 shl 20) { 'T'.code.toByte() })
        val html = body + "<p>x</p><mbp:pagebreak/>".repeat(2000)
        val c = convertToEpub(TestBooks.mobi6(html, TestBooks.Packing.None, exth = exth))
        assertEquals(MobiLimits.MAX_TITLE_CHARS, c.book.meta.title.length)
        assertTrue(c.epub.size < 16 * 1024 * 1024, "${c.epub.size}")
    }

    @Test(timeout = MINUTE)
    fun `ampersands that grow five times over in many sections`() =
        refused(text(("<p>" + "&".repeat(6 shl 20) + pagebreak).repeat(10)), MobiFailure.TooLarge, "EPUB")

    @Test(timeout = MINUTE)
    fun `ampersands that grow five times over in one section`() =
        refused(text("<p>" + "&".repeat(7 shl 20)), MobiFailure.TooLarge, "Section")

    @Test(timeout = MINUTE)
    fun `one section of nearly all the text`() = refused(text("x".repeat(40 shl 20)), MobiFailure.TooLarge, "Section")

    @Test(timeout = MINUTE)
    fun `forty records pointing at one picture`() {
        val picture = byteArrayOf(0xff.toByte(), 0xd8.toByte()) + ByteArray(4 shl 20) { it.toByte() }
        val html = body + (0 until 20).joinToString("") { "<img recindex=\"${2 * it + 1}\"/>" } + "</body></html>"
        val file = TestBooks.mobi6(html, TestBooks.Packing.None, resources = listOf(picture) + List(39) { byteArrayOf(0) })
        val first = 78 + 8 * (1 + (html.length + 4095) / 4096) // the picture's row in the table of records
        for (i in 1 until 40) file.copyInto(file, first + 8 * i, first + 8 * (i % 2), first + 8 * (i % 2) + 4)
        refused(file, MobiFailure.Corrupt, "order")
    }

    @Test(timeout = MINUTE)
    fun `pagebreak with no closing bracket`() = ends(pattern("<pagebreak "))

    @Test(timeout = MINUTE)
    fun `filepos with no bracket near it`() = ends(pattern("filepos=1 "))

    @Test(timeout = MINUTE)
    fun `sixty thousand sections`() = ends(pattern("<mbp:pagebreak/>"))

    @Test(timeout = MINUTE)
    fun `headings that never close`() = ends(pattern("<h1 ", "$body<style>"))

    @Test(timeout = MINUTE)
    fun `tags that never close in the text`() = ends(pattern("<a "))

    @Test(timeout = MINUTE)
    fun `brackets that open nothing`() = ends(pattern("<", "$body<title>"))

    @Test(timeout = MINUTE)
    fun `comments that never close`() = ends(pattern("<!--"))

    @Test(timeout = MINUTE)
    fun `font faces that never close`() {
        val css = "@font-face{".repeat(full / 12)
        ends(TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>"), flows = listOf(css)))
    }

    // A link of 35 bytes becomes an anchor of 4 KB, in the text before any other guard sees it.
    @Test(timeout = MINUTE)
    fun `position links that grow into long anchors`() {
        val chapter = "<p id=\"" + "x".repeat(4000) + "\">" + "kindle:pos:fid:0000:off:0000000001 ".repeat(600_000)
        refused(TestBooks.kf8(listOf(chapter)), MobiFailure.TooLarge, "over")
    }

    @Test(timeout = MINUTE)
    fun `a wide list of items with no group`() = ends(text("$body<dl>" + "<dt>".repeat(400_000)))

    @Test(timeout = MINUTE)
    fun `a wide list of items`() = ends(text(body + "<li>".repeat(400_000)))

    @Test(timeout = MINUTE)
    fun `a wide run of unknown tags`() = ends(text(body + "<x></x>".repeat(200_000)))

    @Test(timeout = MINUTE)
    fun `a wide run of tags that go`() = ends(text("$body<select>" + "<option>".repeat(400_000)))

    @Test(timeout = MINUTE)
    fun `a wide run of dead pictures`() = ends(text(body + "<img alt=x>".repeat(200_000)))

    @Test(timeout = MINUTE)
    fun `tags fostered out of a table`() = ends(text("$body<table>" + "<b></b>".repeat(200_000)))

    @Test(timeout = MINUTE)
    fun `text fostered out of a table`() = ends(text("$body<table>" + "a<i></i>".repeat(200_000)))

    @Test(timeout = MINUTE)
    fun `templates inside templates`() = ends(text(body + "<template>".repeat(400_000)))

    @Test(timeout = MINUTE)
    fun `fonts that fail their checksum still count as unpacked`() {
        val bad = TestBooks.font(ByteArray(30 shl 20), zlib = true, xorKey = null).also { it[it.size - 1]++ }
        val html = body + (1..5).joinToString("") { "<img recindex=\"$it\"/>" }
        refused(TestBooks.mobi6(html, TestBooks.Packing.None, resources = List(5) { bad }), MobiFailure.TooLarge, "Fonts")
    }

    @Test(timeout = MINUTE)
    fun `a file full of pictures converts`() {
        val picture = byteArrayOf(0xff.toByte(), 0xd8.toByte()) + ByteArray(4 shl 20) { (it * 31).toByte() }
        val html = body + (1..30).joinToString("") { "<img recindex=\"$it\"/>" }
        assertTrue(convertToEpub(TestBooks.mobi6(html, TestBooks.Packing.None, resources = List(30) { picture })).epub.size > 120 shl 20)
    }

    @Test(timeout = 20_000)
    fun `empty font faces are not rescanned to the end of the css`() {
        val css = "@font-face{}".repeat((4 shl 20) / 12)
        ends(TestBooks.kf8(listOf("<link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/>"), flows = listOf(css)))
    }

    /** A font record whose stream is cut after 31 MiB of output: Corrupt, once the stream ends. */
    private fun cutFont() = TestBooks.font(ByteArray(31 shl 20), zlib = true, xorKey = null).let { it.copyOf(it.size - 8) }

    @Test(timeout = MINUTE)
    fun `a font cut after 31 MiB is charged for what it inflated`() {
        val html = body + (1..6).joinToString("") { "<img recindex=\"$it\"/>" }
        refused(TestBooks.mobi6(html, TestBooks.Packing.None, resources = List(6) { cutFont() }), MobiFailure.TooLarge, "Fonts")
    }

    @Test(timeout = MINUTE)
    fun `one dead font named many times inflates once`() {
        val html = body + "<img recindex=\"1\"/>".repeat(8_000)
        val r = convertToEpub(TestBooks.mobi6(html, TestBooks.Packing.None, resources = listOf(cutFont())))
        assertEquals(1, r.report.fontsDropped)
    }

    @Test(timeout = MINUTE)
    fun `an FDST of eighty million bytes is refused before it is listed`() {
        val kept = TestBooks.records(TestBooks.kf8(listOf("<p>x</p>"))).dropLast(1)
        val count = (80 shl 20) / 8
        val fdst = ByteArray(12 + count * 8)
        java.nio.ByteBuffer.wrap(fdst).put("FDST".encodeToByteArray()).putInt(12).putInt(count)
        refused(TestBooks.pdb(kept + listOf(fdst)), MobiFailure.TooLarge, "FDST")
    }

    @Test
    fun `out of memory reads as too large`() {
        val failed = convertMobi(TestBooks.mobi6("<p>One</p>")) { throw OutOfMemoryError("test") }
        assertEquals(MobiFailure.TooLarge, assertIs<MobiConversion.Failed>(failed).failure)
    }

    @Test
    fun `a stack overflow reads as nesting and not as size`() {
        val failed = assertIs<MobiConversion.Failed>(convertMobi(TestBooks.mobi6("<p>One</p>")) { throw StackOverflowError() })
        assertEquals(MobiFailure.Corrupt, failed.failure)
        assertContains(failed.detail, "nested")
    }

    @Test
    fun `any other error is not blamed on the book`() {
        assertFailsWith<NoClassDefFoundError> { convertMobi(TestBooks.mobi6("<p>One</p>")) { throw NoClassDefFoundError("test") } }
    }
}
