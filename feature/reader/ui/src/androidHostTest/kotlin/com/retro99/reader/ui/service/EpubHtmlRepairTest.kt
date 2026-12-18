package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EpubHtmlRepairTest {
    private val utf8 = Charsets.UTF_8
    private val message = "This part can't be shown."
    private fun page(head: String, body: String, doctype: String = "<!DOCTYPE html>") =
        "<?xml version='1.0' encoding='utf-8'?>\n$doctype\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">\n$head\n$body\n</html>"

    private fun repaired(input: String): String = makeEpubHtmlRenderable(input, utf8, message).also {
        assertTrue(isRenderableXhtml(it, utf8), "not renderable:\n$it")
    }

    @Test fun wellFormedPageIsUnchanged() {
        val input = page("<head><title>T</title></head>", "<body><p epub:type=\"x\">One &amp; two<br/></p></body>")
        assertEquals(input, repaired(input))
    }

    @Test fun selfClosingHeadOnlyGetsItsCloser() {
        val input = page("<head/>", "<body><p>One</p></body>")
        assertEquals(input.replace("<head/>", "<head></head>"), repaired(input))
    }

    @Test fun namedEntityUnderXhtmlDoctypeIsUnchanged() {
        val input = page(
            "<head><title>T</title></head>", "<body><p>a&nbsp;b</p></body>",
            "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\">",
        )
        assertEquals(input, repaired(input))
    }

    @Test fun unclosedParagraphsAndVoidTagsAreRebuilt() {
        val out = repaired(page("<head></head>", "<body><p>one<p>two<br><img src=\"a.jpg\"></body>"))
        assertTrue("one" in out && "two" in out && "a.jpg" in out)
    }

    @Test fun htmlEntityWithoutXhtmlDoctypeIsRebuilt() {
        val out = repaired(page("<head></head>", "<body><p>a&nbsp;b&mdash;c</p></body>"))
        assertTrue("&nbsp;" !in out && "&mdash;" !in out)
    }

    @Test fun mismatchedAndStrayClosingTagsAreRebuilt() {
        val out = repaired(page("<head></head>", "<body><p><b><i>x</b></i></p></div><p>after</p></body>"))
        assertTrue("after" in out)
    }

    @Test fun headCloserAfterSelfClosingHeadIsRebuilt() {
        repaired(page("<head/></head>", "<body><p>x</p></body>"))
    }

    @Test fun fragmentWithoutHtmlHeadOrBodyGetsThem() {
        val out = repaired("<p>loose text</p>")
        assertTrue("loose text" in out && "<body" in out && "</head>" in out)
    }

    @Test fun epubPrefixWithoutDeclarationIsRebuilt() {
        val out = repaired("<html><head></head><body><section epub:type=\"chapter\"><p>x</section></body></html>")
        assertTrue("epub:type=\"chapter\"" in out)
    }

    @Test fun unknownAttributePrefixIsRebuilt() {
        val out = repaired("<html><head></head><body><p foo:bar=\"1\">kept</p></body></html>")
        assertTrue("kept" in out, out)
    }

    @Test fun unreadablePageIsRenderableAndEscapesTheMessage() {
        val out = unreadablePage("Can't show <this> & that", utf8)
        assertTrue(isRenderableXhtml(out, utf8), out)
        assertTrue("show &lt;this&gt; &amp; that" in out, out)
    }
}
