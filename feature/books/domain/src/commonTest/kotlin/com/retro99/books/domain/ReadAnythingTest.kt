package com.retro99.books.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadAnythingTest {
    @Test
    fun `a bare link is a link`() = assertEquals("https://example.org/a/b?x=1", ReadAnything.linkIn("  https://example.org/a/b?x=1\n"))

    @Test
    fun `a title and a link from a share sheet is a link`() =
        assertEquals("https://example.org/post", ReadAnything.linkIn("A fine post - Example Blog https://example.org/post"))

    @Test
    fun `a closing full stop is not part of the link`() = assertEquals("https://example.org/post", ReadAnything.linkIn("See https://example.org/post."))

    @Test
    fun `text that only mentions a link is text`() {
        assertNull(ReadAnything.linkIn("word ".repeat(80) + "https://example.org/post"))
        assertNull(ReadAnything.linkIn("https://example.org/a and https://example.org/b"))
        assertNull(ReadAnything.linkIn("no link here"))
    }

    @Test
    fun `an empty or blank share is no document`() {
        assertNull(ReadAnything.documentFromText(""))
        assertNull(ReadAnything.documentFromText(" \n\t \r\n\u0000 "))
    }

    @Test
    fun `shared text with odd line breaks keeps its words and is named by its first line`() {
        val odd = "\r\n\r\n  The harbour was quiet\r\nthat morning, and the boats\rlay still.\n\n\n\nA gull\u000Cwalked the quay.\r\n"
        val doc = assertNotNull(ReadAnything.documentFromText(odd))
        assertEquals("The harbour was quiet.txt", doc.fileName)
        assertTrue(doc.bytes.decodeToString().startsWith("The harbour was quiet"))
        assertTrue("\u0000" !in doc.bytes.decodeToString())
    }

    @Test
    fun `a line broken in the middle of a sentence is joined and a real line end is kept`() {
        val text = ReadAnything.documentFromText("The harbour was quiet that morning and\nthe boats lay still in the grey water of\nthe bay.\n\nA gull walked the quay.\nHeadline one\nHeadline two")!!.bytes.decodeToString()
        assertEquals("The harbour was quiet that morning and the boats lay still in the grey water of the bay.\n\nA gull walked the quay.\nHeadline one\nHeadline two", text)
    }

    @Test
    fun `a first line with path characters or a huge length gives a safe file name`() {
        assertEquals("a b c d", ReadAnything.fileNameFor("a/b\\c:d"))
        assertEquals(60, ReadAnything.fileNameFor("x".repeat(500)).length)
        assertEquals("Pasted text", ReadAnything.fileNameFor("///"))
        assertEquals("Pasted text", ReadAnything.fileNameFor("..."))
    }

    @Test
    fun `a very long paste is kept whole`() {
        val long = (1..60_000).joinToString("\n\n") { "Paragraph number $it says something short." }
        val doc = assertNotNull(ReadAnything.documentFromText(long))
        assertEquals(long.length, doc.bytes.decodeToString().length)
        assertEquals("Paragraph number 1 says something short.txt", doc.fileName)
    }

    @Test
    fun `a link to a PDF is a PDF whatever the server calls it`() {
        assertEquals(LinkKind.Pdf, ReadAnything.linkKind("application/pdf", "https://example.org/paper"))
        assertEquals(LinkKind.Pdf, ReadAnything.linkKind("application/octet-stream", "https://example.org/paper.PDF?download=1"))
        assertEquals(LinkKind.Pdf, ReadAnything.linkKind(null, "https://example.org/paper.pdf#page=3"))
    }

    @Test
    fun `html text epub and the rest`() {
        assertEquals(LinkKind.Html, ReadAnything.linkKind("text/html; charset=utf-8", "https://example.org/"))
        assertEquals(LinkKind.Html, ReadAnything.linkKind(null, "https://example.org/"))
        assertEquals(LinkKind.Text, ReadAnything.linkKind("text/plain", "https://example.org/a.txt"))
        assertEquals(LinkKind.Epub, ReadAnything.linkKind("application/epub+zip", "https://example.org/a"))
        assertEquals(LinkKind.Unsupported, ReadAnything.linkKind("image/png", "https://example.org/a.png"))
        assertEquals(LinkKind.Unsupported, ReadAnything.linkKind("video/mp4", "https://example.org/a"))
    }

    @Test
    fun `a poem a song and a list keep their lines`() {
        val poem = "Roses are red,\nviolets are blue,\nsugar is sweet\nand so are you"
        assertEquals(poem, ReadAnything.documentFromText(poem)!!.bytes.decodeToString())
        val lyric = "Twinkle twinkle little star\nhow I wonder what you are\nup above the world so high\nlike a diamond in the sky"
        assertEquals(lyric, ReadAnything.documentFromText(lyric)!!.bytes.decodeToString())
        val list = "Shopping:\n- milk and eggs from the shop\n- bread that is baked today\n1. call the plumber about the pipe\n2) pay the bill that came by post"
        assertEquals(list, ReadAnything.documentFromText(list)!!.bytes.decodeToString())
    }
}
