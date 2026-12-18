package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A fixed min-width wider than the screen made a whole chapter wider than the screen (QA-BUG-0725). */
class EpubMinWidthCapTest {

    // wsexport's template style for a Wikisource chapter: 32em is 512 px at 16 px, wider than a 411 dp phone.
    private val wikisource = """<head><style typeof="mw:Extension/templatestyles"><![CDATA[.mw-parser-output .prp-pages-output .chapter{margin:3em auto;text-align:justify;text-indent:1.5em;max-width:42em;min-width:32em}]]></style></head>"""

    @Test
    fun `the Wikisource chapter min-width is capped at the page`() {
        val out = capFixedMinWidths(wikisource)
        assertTrue("min-width:min(32em, 100%)}" in out, out)
        assertTrue("max-width:42em;" in out, out)
    }

    @Test
    fun `a style attribute is capped too`() {
        assertEquals("""<div style="color:red; min-width: min(300px, 100%)">x</div>""", capFixedMinWidths("""<div style="color:red; min-width: 300px">x</div>"""))
    }

    @Test
    fun `a custom property whose name ends in min-width is left alone`() {
        // Same answer as the web twin capMinWidths in book-files.mjs (web/tools/wide-page-check.mjs).
        val css = "<style>.a{--\u00e9min-width:32em}</style>"
        assertEquals(css, capFixedMinWidths(css))
    }

    @Test
    fun `an important flag stays`() {
        assertEquals("<style>.a{min-width:min(20em, 100%) !important}</style>", capFixedMinWidths("<style>.a{min-width:20em !important}</style>"))
    }

    @Test
    fun `other widths and keywords are left alone`() {
        val css = "<style>.a{min-width:0}.b{min-width:min-content}.c{min-width:50%}.d{max-width:42em}.e{min-width:min(10em, 100%)}.f{--min-width:9em}</style>"
        assertEquals(css, capFixedMinWidths(css))
    }

    @Test
    fun `text outside a style is left alone`() {
        val html = "<body><p>Set min-width:32em on it.</p></body>"
        assertEquals(html, capFixedMinWidths(html))
    }

    @Test
    fun `a linked stylesheet is capped`() {
        assertEquals(".chapter{max-width:42em;min-width:min(32em, 100%)}", capFixedMinWidthsInCss(".chapter{max-width:42em;min-width:32em}"))
        assertEquals(".a{min-width:min(9px, 100%)!important}", capFixedMinWidthsInCss(".a{min-width:9px!important}"))
    }

    @Test
    fun `css file bytes are capped and bytes that are not utf-8 are left alone`() {
        assertEquals(".a{min-width:min(9em, 100%)}", capCssBytes(".a{min-width:9em}".encodeToByteArray()).decodeToString())
        val latin = "/* ".encodeToByteArray() + 0xE9.toByte() + " */.a{min-width:9em}".encodeToByteArray()
        assertTrue(latin.contentEquals(capCssBytes(latin)))
    }

    @Test
    fun `a comment is left alone`() {
        val css = "<style>/* .x{min-width:32em} */ .a{min-width:20em}</style>"
        assertEquals("<style>/* .x{min-width:32em} */ .a{min-width:min(20em, 100%)}</style>", capFixedMinWidths(css))
        assertEquals("/* min-width:32em; */", capFixedMinWidthsInCss("/* min-width:32em; */"))
    }

    @Test
    fun `a quoted string is left alone`() {
        assertEquals(".a::before{content:\"min-width:32em;\"}", capFixedMinWidthsInCss(".a::before{content:\"min-width:32em;\"}"))
        assertEquals(".a::before{content:'x;min-width:32em;'}.b{min-width:min(5em, 100%)}", capFixedMinWidthsInCss(".a::before{content:'x;min-width:32em;'}.b{min-width:5em}"))
        val attr = """<div style="content:'min-width:32em;'; min-width: min(300px, 100%)">x</div>"""
        assertEquals(attr, capFixedMinWidths("""<div style="content:'min-width:32em;'; min-width: 300px">x</div>"""))
    }

    @Test
    fun `a media query min-width is not rewritten`() {
        val css = "@media (min-width:30em){.a{color:red}}@media screen and (min-width: 40em) and (max-width:60em){.b{color:blue}}"
        assertEquals(css, capFixedMinWidthsInCss(css))
        assertEquals("<style>$css</style>", capFixedMinWidths("<style>$css</style>"))
    }
}
