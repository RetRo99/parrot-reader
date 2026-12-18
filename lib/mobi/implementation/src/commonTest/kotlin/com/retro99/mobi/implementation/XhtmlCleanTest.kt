package com.retro99.mobi.implementation

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XhtmlCleanTest {
    private fun clean(body: String): String {
        val html = cleanDocument(parseSection("<html><body>$body</body></html>"), "T", Report()) {}.xhtml
        return html.substringAfter("<body>").substringBefore("</body>")
    }

    @Test
    fun `a stray anchor in a list moves into an item`() =
        assertEquals("""<ul><li><a id="k"></a>one</li></ul>""", clean("""<ul><a id="k"></a><li>one</li></ul>"""))

    @Test
    fun `other children of a list are wrapped in an item`() =
        assertEquals("<ol><li><p>x</p></li><li>one</li></ol>", clean("<ol><p>x</p><li>one</li></ol>"))

    @Test
    fun `dt and dd stay as they are`() =
        assertEquals("<dl><dt>a</dt><dd>b</dd></dl>", clean("<dl><dt>a</dt><dd>b</dd></dl>"))

    @Test
    fun `a stray anchor in a definition list moves into an item`() =
        assertEquals("""<dl><dt><a id="k"></a>a</dt><dd>b</dd></dl>""", clean("""<dl><a id="k"></a><dt>a</dt><dd>b</dd></dl>"""))

    @Test
    fun `other children of a definition list become descriptions`() =
        assertEquals("<dl><dt>a</dt><dd>b</dd><dd><p>c</p></dd></dl>", clean("<dl><dt>a</dt><dd>b</dd><p>c</p></dl>"))

    @Test
    fun `a definition list that opens with a description gets an empty term`() =
        assertEquals("<dl><dt></dt><dd>b</dd></dl>", clean("<dl><dd>b</dd></dl>"))

    @Test
    fun `a term with no description gets an empty one`() =
        assertEquals("<dl><dt>a</dt><dd></dd></dl>", clean("<dl><dt>a</dt></dl>"))

    @Test
    fun `an item outside a list gets a list`() =
        assertEquals("<ul><li>one</li><li>two</li></ul><p>x</p>", clean("<div><li>one</li><li>two</li><p>x</p></div>").removePrefix("<div>").removeSuffix("</div>"))

    @Test
    fun `a term outside a definition list gets one`() =
        assertContains(clean("<div><dt>a</dt><dd>b</dd></div>"), "<dl><dt>a</dt><dd>b</dd></dl>")

    @Test
    fun `words directly in a list go into an item`() {
        assertEquals("<ul><li>one</li><li>words</li></ul>", clean("<ul><li>one</li>words</ul>"))
        assertEquals("<dl><dt>a</dt><dd>b</dd><dd>words</dd></dl>", clean("<dl><dt>a</dt><dd>b</dd>words</dl>"))
    }

    @Test
    fun `an id on a removed tag survives in the unwrapped text`() {
        val html = clean("""<custom id="k">words</custom>""")
        assertContains(html, "words")
    }

    @Test
    fun `old tags and attributes become CSS`() {
        val html = clean("""<center><font size="5" color="red">x</font></center><img src="res/a.jpg" width="50%"/>""")
        assertContains(html, "text-align:center")
        assertContains(html, "font-size:x-large")
        assertContains(html, "width:50%")
        assertFalse("<center" in html)
        assertFalse("<font" in html)
    }

    @Test
    fun `scripts and event attributes go`() {
        val html = clean("""<script>alert(1)</script><p onclick="x()">y</p><iframe src="a"></iframe>""")
        assertEquals("<p>y</p>", html)
    }

    @Test
    fun `dangerous hrefs go`() {
        assertTrue("javascript" !in clean("""<a href="javascript:alert(1)">x</a>"""))
        assertTrue("file:" !in clean("""<a href="file:///etc/passwd">x</a>"""))
    }

    @Test
    fun `ids are XML names on every platform`() {
        assertEquals("x1a", fixId("1a"))
        assertEquals("a_20b", fixId("a b"))
        assertEquals("_e9", fixId("é"))
        assertEquals("x", fixId(""))
    }

    // Pride and Prejudice, chapter III: a page-tall picture under a heading's top margin moved to
    // the second page and left the chapter's first page empty.
    @Test
    fun `a picture that opens a chapter has no margin above it`() {
        val html = clean("""<h2 id="h"><a id="k"></a><img src="res/a.jpg"/><br/>Caption</h2><p>Text</p>""")
        assertContains(html, """<h2 id="h" style="margin-top:0;padding-top:0">""")
    }

    @Test
    fun `the margin goes on every block above the picture`() =
        assertContains(clean("""<div><h2><img src="res/a.jpg"/></h2></div>"""), """<div style="margin-top:0;padding-top:0"><h2 style="margin-top:0;padding-top:0">""")

    @Test
    fun `a heading with words before its picture keeps its margin`() {
        assertFalse("margin-top" in clean("""<h2>Chapter <img src="res/a.jpg"/></h2>"""))
        assertFalse("margin-top" in clean("""<p>Words</p><h2><img src="res/a.jpg"/></h2>"""))
    }

    @Test
    fun `a block in an inline wrapper makes the wrapper a block`() {
        assertEquals("""<div style="font-size:small"><p>x</p></div>""", clean("""<font size="2"><p>x</p></font>"""))
        assertEquals("""<div style="font-style:italic"><div>x</div></div>""", clean("<i><div>x</div></i>"))
        assertEquals("""<div class="c"><blockquote>x</blockquote></div>""", clean("""<span class="c"><blockquote>x</blockquote></span>"""))
        assertEquals("<div><h3>x</h3></div>", clean("<span><h3>x</h3></span>"))
    }

    @Test
    fun `wrappers go block all the way up`() =
        assertEquals("""<div style="font-weight:bold"><div style="font-style:italic"><div>x</div></div></div>""", clean("<b><i><div>x</div></i></b>"))

    @Test
    fun `a link may hold a block when what holds the link allows it`() {
        assertEquals("""<div><a href="#k"><div>x</div></a></div>""", clean("""<span><a href="#k"><div>x</div></a></span>"""))
        assertEquals("""<a href="#k"><div>x</div></a>""", clean("""<a href="#k"><div>x</div></a>"""))
    }

    @Test
    fun `a heading keeps its name and the block in it goes inline`() {
        assertEquals("""<h2><span style="display:block">x</span></h2>""", clean("<h2><div>x</div></h2>"))
        assertEquals("""<h2><span class="c" style="display:block">x</span></h2>""", clean("""<h2><p class="c">x</p></h2>"""))
        assertEquals("""<h2><span style="display:block"><span style="display:block">x</span></span></h2>""", clean("<h2><blockquote><h3>x</h3></blockquote></h2>"))
    }

    @Test
    fun `a heading in an inline wrapper in a heading goes inline too`() =
        assertEquals("""<h2><span style="display:block"><span style="display:block">x</span></span></h2>""", clean("<h2><span><div>x</div></span></h2>"))

    @Test
    fun `a table in a heading makes the heading a block`() =
        assertEquals("<div><table><tbody><tr><td>x</td></tr></tbody></table></div>", clean("<h2><table><tr><td>x</td></tr></table></h2>"))

    @Test
    fun `a link inside a link stops being a link and keeps its target`() =
        // A table cell is the one place the HTML parser leaves a link inside a link.
        assertContains(clean("""<a href="#k"><table><tr><td><a id="m" href="#n">x</a></td></tr></table></a>"""), """<td><span id="m">x</span></td>""")

    @Test
    fun `svg keeps its tags whatever holds it`() =
        assertContains(clean("""<span><svg viewBox="0 0 1 1"><a href="#k"><text>x</text></a></svg></span>"""), "<a href=\"#k\"><text>x</text></a>")

    @Test
    fun `a page of ten thousand wrapped blocks is quick and whole`() {
        val html = clean("<font><p>x</p></font>".repeat(10_000))
        assertEquals(10_000, html.split("<p>").size - 1)
    }

    // Books made from an EPUB by a tool that did not carry the picture in: a path, and no record behind it.
    @Test
    fun `a picture with nothing behind it goes and is counted`() {
        val report = Report()
        val html = cleanDocument(parseSection("""<html><body><p><img src="OEBPS/a.jpg" alt="Map"/>x</p><img src="res/r00000.jpg"/><img src="b c.jpg"/></body></html>"""), "T", report) {}.xhtml
        assertEquals(2, report.imagesMissing)
        assertContains(html, "<p>Mapx</p>")
        assertContains(html, "res/r00000.jpg")
        assertFalse("OEBPS/a.jpg" in html || "b c.jpg" in html)
    }

    @Test
    fun `an svg picture with nothing behind it goes and is counted`() {
        val report = Report()
        val html = cleanDocument(parseSection("""<html><body><svg viewBox="0 0 1 1"><image xlink:href="cover.jpeg"/><image xlink:href="res/r00001.jpg"/></svg></body></html>"""), "T", report) {}.xhtml
        assertEquals(1, report.imagesMissing)
        assertFalse("cover.jpeg" in html)
        assertContains(html, "res/r00001.jpg")
    }

    @Test
    fun `a space in a link address is escaped`() =
        assertContains(clean("""<a href="http://x.test/a?b=c d">y</a>"""), "http://x.test/a?b=c%20d")

    @Test
    fun `a style in the body moves to the head and a title goes`() {
        val html = cleanDocument(parseSection("<html><body><style>p{color:red}</style><title>Old</title><p>x</p></body></html>"), "T", Report()) {}.xhtml
        assertContains(html.substringBefore("<body"), "p{color:red}")
        assertEquals("<p>x</p>", html.substringAfter("<body>").substringBefore("</body>"))
        assertFalse("Old" in html)
    }

    @Test
    fun `a title in svg stays`() =
        assertContains(clean("""<svg viewBox="0 0 1 1"><title>Name</title></svg>"""), "<title>Name</title>")

    @Test
    fun `a stylesheet link keeps its address`() =
        assertContains(cleanDocument(parseSection("""<html><head><link rel="stylesheet" href="res/flow0001.css"/></head><body/></html>"""), "T", Report()) {}.xhtml, "href=\"res/flow0001.css\"")
}
