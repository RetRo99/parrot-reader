package com.retro99.mobi.implementation

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

/** SVG from an untrusted file reaches a WebView with a script bridge, so only a short list of SVG gets through. */
class SvgSanitizeTest {
    private fun clean(body: String): String =
        cleanDocument(parseSection("<html><body>$body</body></html>"), "T", Report()) {}.xhtml.substringAfter("<body>").substringBefore("</body>")

    private fun assertGone(out: String, vararg bad: String) {
        for (b in bad) assertFalse(b.lowercase() in out.lowercase(), "'$b' survived in: $out")
    }

    @Test
    fun `an event attribute on svg and on its shapes goes`() {
        val out = clean("""<svg viewBox="0 0 9 9" onload="alert(1)"><rect width="1" height="1" onclick="x()" ONMOUSEOVER="y()"/></svg>""")
        assertGone(out, "onload", "onclick", "onmouseover", "alert")
        assertContains(out, "<rect")
    }

    @Test
    fun `a script in svg goes with its code`() {
        val out = clean("""<svg><script>alert(1)</script><ScRiPt href="x.js"></ScRiPt><rect width="1" height="1"/></svg>""")
        assertGone(out, "script", "alert", "x.js")
        assertContains(out, "<rect")
    }

    @Test
    fun `a foreignObject goes with what it holds`() {
        val out = clean("""<svg><foreignObject width="9" height="9"><iframe src="http://evil.test"></iframe><p onclick="x()">hi</p></foreignObject></svg>""")
        assertGone(out, "foreignobject", "iframe", "evil.test", "onclick")
    }

    @Test
    fun `animate and set that aim at an address go`() {
        val out = clean(
            """<svg><a href="#k"><text>x</text><animate attributeName="href" values="javascript:alert(1)"/><set attributeName="href" to="javascript:alert(2)"/></a></svg>""",
        )
        assertGone(out, "animate", "<set", "attributename", "javascript", "alert")
        assertContains(out, "<text>x</text>")
    }

    @Test
    fun `a javascript address on a link or a use goes`() {
        val out = clean(
            """<svg><a xlink:href="javascript:alert(1)"><text>x</text></a><a href=" JavaScript:alert(2)"><text>y</text></a><use href="javascript:alert(3)"/></svg>""",
        )
        assertGone(out, "javascript", "alert")
        assertContains(out, "<text>x</text>")
        assertContains(out, "<text>y</text>")
    }

    @Test
    fun `only an address inside the book stays on svg`() {
        val out = clean(
            """<svg><a href="#k"><text>a</text></a><a xlink:href="http://evil.test/p"><text>b</text></a>""" +
                """<use xlink:href="http://evil.test/x.svg#a"/><image href="//evil.test/p.png" width="1" height="1"/><image xlink:href="https://evil.test/q.png"/>""" +
                """<image xlink:href="res/r00001.jpg" width="1" height="1"/></svg>""",
        )
        assertGone(out, "evil.test")
        assertContains(out, "href=\"#k\"")
        assertContains(out, "res/r00001.jpg")
    }

    @Test
    fun `an svg picture may be a data image and nothing else in data`() {
        val out = clean("""<svg><image href="data:image/png;base64,AAAA" width="1" height="1"/><image href="data:text/html;base64,PHNjcmlwdD4=" width="1" height="1"/></svg>""")
        assertContains(out, "data:image/png;base64,AAAA")
        assertGone(out, "text/html")
    }

    @Test
    fun `an svg that is only active content leaves nothing active`() {
        val out = clean("""<SVG ONLOAD="alert(1)"><SCRIPT>alert(2)</SCRIPT><FOREIGNOBJECT><BODY ONLOAD="alert(3)"></BODY></FOREIGNOBJECT></SVG>""")
        assertGone(out, "onload", "alert", "script", "foreignobject")
    }

    @Test
    fun `shapes and text and gradients stay`() {
        val out = clean(
            """<svg viewBox="0 0 9 9"><defs><linearGradient id="g"><stop offset="0" stop-color="red"/></linearGradient></defs>""" +
                """<path d="M0 0L9 9" fill="url(#g)"/><circle r="1" cx="1" cy="1"/><text x="1" y="1"><tspan>t</tspan></text><title>Name</title></svg>""",
        )
        for (tag in listOf("<path", "<circle", "<tspan>t</tspan>", "<stop", "<title>Name</title>")) assertContains(out, tag)
        assertContains(out.lowercase(), "lineargradient")
    }

    @Test
    fun `svg in a Kindle file is cleaned too`() {
        val html = """<html><body><p>Alpha</p><svg onload="alert(1)"><script>alert(2)</script><a xlink:href="javascript:alert(3)"><text>x</text></a></svg></body></html>"""
        val e = epub(TestBooks.mobi6(html))
        val text = e.names.filter { it.endsWith(".xhtml") && "nav" !in it }.joinToString(" ") { e.text(it) }
        assertContains(text, "Alpha")
        assertGone(text, "onload", "alert", "script", "javascript")
    }

    @Test
    fun `svg in an HTML file is cleaned too`() {
        val html = """<html><head><title>T</title></head><body><p>Alpha beta gamma.</p><svg onload="alert(1)"><script>alert(2)</script><animate attributeName="href" values="javascript:alert(3)"/></svg></body></html>"""
        val c = convertDocument(html.encodeToByteArray(), "x.html") as com.retro99.mobi.api.MobiConversion.Converted
        val e = TestEpub(c.epub)
        val text = e.names.filter { it.endsWith(".xhtml") && "nav" !in it }.joinToString(" ") { e.text(it) }
        assertContains(text, "Alpha beta gamma.")
        assertGone(text, "onload", "alert", "script", "animate", "javascript")
    }

    @Test
    fun `an address under any namespace prefix and a namespace declaration inside the svg go`() {
        val out = clean(
            """<svg xmlns="http://www.w3.org/2000/svg"><a xmlns:x="http://www.w3.org/1999/xlink" x:href="javascript:alert(1)"><text>x</text></a>""" +
                """<image xmlns:q="http://www.w3.org/1999/xlink" q:href="http://evil.test/p.png" width="1" height="1"/>""" +
                """<use XL:HREF="http://evil.test/s.svg#a"/></svg>""",
        )
        assertGone(out, "javascript:", "evil.test", "xmlns:x=", "xmlns:q=", "x:href", "q:href")
        assertContains(out, "<text>")
    }

    @Test
    fun `a style that loads an address and an svg picture inside an svg go`() {
        val out = clean(
            """<svg><rect width="1" height="1" style="fill:url(http://evil.test/t.svg#g);stroke:red"/>""" +
                """<rect width="1" height="1" style="behavior:expression(alert(1))"/>""" +
                """<image href="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=" width="1" height="1"/>""" +
                """<rect width="1" height="1" style="fill:url(#grad)"/></svg>""",
        )
        assertGone(out, "evil.test", "expression", "image/svg+xml")
        assertContains(out, "url(#grad)")
    }
}
