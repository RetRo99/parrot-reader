package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Main-text extraction on five saved pages in resources/articles: made up, or public domain (Carroll's Alice, 1865). */
class ArticleTest {
    private fun page(name: String) = ArticleTest::class.java.getResource("/articles/$name")!!.readText()
    private fun article(name: String) = assertNotNull(extractArticle(page(name), "https://example.org/$name"), "no article in $name")
    private fun plain(a: Article) = com.fleeksoft.ksoup.Ksoup.parse(a.html).body().text()

    @Test
    fun `a blog post keeps its text and byline and drops menus ads comments and footer`() {
        val a = article("blog.html")
        val text = plain(a)
        assertEquals("The Lighthouse Keeper's Almanac", a.title)
        assertEquals("Ada Example", a.byline)
        assertContains(text, "ninety-two steps")
        assertContains(text, "What the greys meant")
        for (junk in listOf("Accept all cookies", "Shop merchandise", "Popular posts", "cheap watches", "Privacy policy", "BUY-NOW-SCRIPT")) {
            assertFalse(junk in text, "kept: $junk")
        }
    }

    @Test
    fun `a page of plain divs is found by its paragraphs`() {
        val a = article("divs-gutenberg.html")
        val text = plain(a)
        assertContains(text, "White Rabbit with pink eyes")
        assertContains(text, "Down the Rabbit-Hole")
        assertFalse("Log in" in text || "Donate" in text || "Terms of use" in text, text)
    }

    @Test
    fun `an encyclopedia page loses its info box edit links reference list and nav box`() {
        val a = article("wiki-like.html")
        val text = plain(a)
        assertEquals("Harbour seal", a.title)
        assertContains(text, "Pups can swim within hours of birth")
        assertContains(text, "Baja California")
        for (junk in listOf("Conservation status", "[edit]", "A made-up reference", "Pinnipeds", "Random article")) assertFalse(junk in text, "kept: $junk")
    }

    @Test
    fun `an old table layout page gives its paragraphs and not its link column`() {
        val a = article("old-table-layout.html")
        val text = plain(a)
        assertEquals("Notes on Tea", a.title)
        assertContains(text, "Warm the pot first")
        assertFalse("Guestbook" in text || "Visitors" in text, text)
    }

    @Test
    fun `an app shell with no text is not an article`() {
        assertNull(extractArticle(page("app-shell.html"), "https://example.org/app"))
    }

    @Test
    fun `the source link is on the page and in the description`() {
        val a = article("blog.html")
        assertContains(a.html, "Source: <a href=\"https://example.org/blog.html\">")
        assertContains(a.html, "<meta name=\"description\" content=\"https://example.org/blog.html\">")
    }

    @Test
    fun `the extracted page imports as a book with its title and text`() {
        val a = article("blog.html")
        val converted = assertIs<MobiConversion.Converted>(convertDocument(a.html.encodeToByteArray(), "The Lighthouse Keeper's Almanac.html"))
        val epub = TestEpub(converted.epub)
        val text = epub.names.filter { it.endsWith(".xhtml") }.joinToString(" ") { epub.text(it) }
        assertContains(text, "ninety-two steps")
        assertContains(text, "Source:")
        assertTrue("Shop merchandise" !in text)
    }

    @Test
    fun `the page's own title heading is not repeated when it differs only in quotes or case`() {
        val body = "<p>" + "A long enough sentence about a lantern and a harbour, written for this test. ".repeat(4) + "</p>"
        val a = assertNotNull(extractArticle("<html><head><title>Al's Tale</title></head><body><article><h1>AL\u2019S  TALE</h1>$body</article></body></html>", null))
        assertEquals(1, Regex("<h1").findAll(a.html).count(), a.html)
    }

    @Test
    fun `a page wrapped in one form keeps its article text`() {
        val a = article("aspnet-form.html")
        val text = plain(a)
        assertContains(text, "Springs come after the new and the full moon")
        assertContains(text, "Read the table from the left")
        assertFalse("Refresh" in text || "Page rendered" in text, text)
    }

    @Test
    fun `ten thousand nested divs end without an exception`() {
        val html = "<html><body>" + "<div>".repeat(10_000) + "<p>" + "A paragraph deep inside, long enough to count as text for this test. ".repeat(5) + "</p>" + "</div>".repeat(10_000) + "</body></html>"
        val started = System.nanoTime()
        // A background thread on a phone has about 1 MB of stack: 512 KB here so the test is as hard as that.
        var thrown: Throwable? = null
        val worker = Thread(null, { thrown = runCatching { extractArticle(html, "https://example.org/deep") }.exceptionOrNull() }, "deep", 512 * 1024)
        worker.start(); worker.join()
        assertNull(thrown, "extractArticle threw $thrown") // an article or null, never a throw
        assertTrue((System.nanoTime() - started) / 1_000_000 < 15_000, "took too long")
    }

    @Test
    fun `a five megabyte page finishes quickly and keeps its last paragraph`() {
        val paragraph = "<div class=\"row\"><p>Paragraph %d of a very long page, with commas, clauses and enough words to be a paragraph of its own. ${"More running text, in clauses. ".repeat(30)}</p></div>\n"
        val html = buildString {
            append("<html><head><title>Long page</title></head><body><article>")
            var i = 0
            while (length < 5 shl 20) append(paragraph.format(i++))
            append("</article></body></html>")
        }
        val started = System.nanoTime()
        val a = assertNotNull(extractArticle(html, null))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertContains(a.html, "Paragraph ${html.lines().size - 3}")
        assertTrue(ms < 15_000, "took $ms ms")
    }
}
