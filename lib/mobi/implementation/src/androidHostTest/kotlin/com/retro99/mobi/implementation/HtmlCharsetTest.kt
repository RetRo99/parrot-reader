package com.retro99.mobi.implementation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** htmlCharset on hostile <meta> tags: it must finish quickly. Run on the host so a runaway regex is caught by a timeout. */
class HtmlCharsetTest {
    private fun within1s(html: String): String? {
        var result: String? = "unset"
        val t = Thread { result = htmlCharset(html.encodeToByteArray()) }.apply { isDaemon = true; start() }
        t.join(1000)
        assertFalse(t.isAlive, "htmlCharset did not return within 1 s")
        return result
    }

    private fun attrs(n: Int) = (1..n).joinToString(" ") { "a$it=\"v$it\"" }

    @Test
    fun `a meta with 40 quoted attributes and no charset returns at once`() {
        assertEquals(null, within1s("<html><head><meta ${attrs(40)}>"))
    }

    @Test
    fun `a charset after 40 quoted attributes is found at once`() {
        assertEquals("iso-8859-2", within1s("<html><head><meta ${attrs(40)} charset=iso-8859-2>"))
    }

    @Test
    fun `an unterminated quote ends the tag at the next greater-than sign`() {
        // The lone quote is skipped as text: the tag ends at the first ">" after it, so the charset in the next tag is the one found.
        assertEquals("iso-8859-2", within1s("<html><head><meta name=\"x charset=koi8-r><meta charset=iso-8859-2>"))
        assertEquals(null, within1s("<html><head><meta name='x><title>a</title>"))
        assertEquals(null, within1s("""<meta name="a tag cut off before the buffer ends"""))
    }

    @Test
    fun `charset text in unrelated attributes never overrides the actual declaration`() {
        assertEquals("iso-8859-2", within1s("""<meta name="charset=koi8-r" charset=iso-8859-2>"""))
        assertEquals("iso-8859-2", within1s("""<meta name="description" content="charset=koi8-r"><meta charset=iso-8859-2>"""))
    }

    @Test
    fun `an unterminated attribute cannot close on a quote in the next meta`() {
        val tags = """<meta name="broken charset=koi8-r><meta charset="iso-8859-2">"""
        assertEquals("iso-8859-2", within1s(tags))
    }

    @Test
    fun `an embedded tag in a quoted attribute does not hide the charset`() {
        val meta = """<meta data-note="literal ><span> example" charset=iso-8859-2>"""
        assertEquals("iso-8859-2", within1s(meta))
    }

    @Test
    fun `an embedded meta in a quoted attribute does not declare a charset`() {
        val meta = """<meta data-note="literal ><meta charset=koi8-r> example" name=description>"""
        assertEquals(null, within1s(meta))
    }

    @Test
    fun `the HTML meta declaration wins over a stale XML header`() {
        for (stale in listOf("utf-8", "windows-1252")) {
            val html = """<?xml version="1.0" encoding="$stale"?><html><head><meta charset="iso-8859-2">"""
            assertEquals("iso-8859-2", within1s(html))
        }
    }

    @Test
    fun `XHTML keeps its XML encoding ahead of HTML meta`() {
        val xhtml = """<?xml version="1.0" encoding="windows-1250"?><html><head><meta charset="iso-8859-2"/>"""
        assertEquals("windows-1250", htmlCharset(xhtml.encodeToByteArray(), xhtml = true))
    }

    @Test
    fun `a content type pragma can declare a charset after a quoted bracket`() {
        val meta = """<meta data-note="chapter > section" content="text/html; charset=windows-1251" http-equiv="Content-Type">"""
        assertEquals("windows-1251", within1s(meta))
    }

    @Test
    fun `a declaration after a byte order mark is read`() {
        assertEquals("windows-1250", within1s("﻿<?xml version=\"1.0\" encoding=\"windows-1250\"?><html>"))
    }
}
