package com.retro99.reader.ui.navigator

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the real text-anchor page script in node against a stub DOM. A cut that lands between
 * the two halves of an emoji made encodeURIComponent throw "URI malformed", so the page gave
 * no anchor at all. Skipped where node is not installed.
 */
class TextAnchorEmojiCutTest {

    private val emoji = "😀"
    private val encodedEmoji = "%F0%9F%98%80"

    @Test
    fun `first visible character in the middle of an emoji keeps the emoji whole`() {
        // "Hi " is 3 units; the emoji's second half is at 4, where the page becomes visible.
        val result = run("Hi $emoji there", firstVisible = 4)
        assertEquals("""{"status":"success","before":"Hi%20","after":"$encodedEmoji%20there"}""", result)
    }

    @Test
    fun `400 character cut through an emoji keeps the emoji whole`() {
        // before.slice(-400) of these 402 units would start on the emoji's second half.
        val text = "a$emoji" + "b".repeat(399) + " end"
        val result = run(text, firstVisible = 402)
        assertEquals("""{"status":"success","before":"$encodedEmoji${"b".repeat(399)}","after":"%20end"}""", result)
    }

    @Test
    fun `600 character cut through an emoji leaves the emoji out`() {
        // after.slice(0, 600) would end on the emoji's first half.
        val result = run("b".repeat(599) + emoji + "c", firstVisible = 0)
        assertEquals("""{"status":"success","before":"","after":"${"b".repeat(599)}"}""", result)
    }

    private fun run(text: String, firstVisible: Int): String {
        val node = listOf("/opt/homebrew/bin/node", "/usr/local/bin/node", "/usr/bin/node")
            .firstOrNull { File(it).canExecute() }
        assumeTrue("node is not installed", node != null)
        val program = """
            globalThis.window = { innerWidth: 100, innerHeight: 100 };
            globalThis.NodeFilter = { SHOW_TEXT: 4, FILTER_ACCEPT: 1, FILTER_REJECT: 2 };
            const nodes = [{ nodeValue: ${jsString(text)}, parentElement: { tagName: 'P' } }];
            const box = (shown) => { const v = shown ? 10 : 0; return { left: 0, top: 0, right: v, bottom: v, width: v, height: v }; };
            globalThis.document = {
                body: {},
                createTreeWalker: () => { let i = 0; return { nextNode: () => nodes[i++] || null }; },
                createRange: () => {
                    const r = { setStart(n, o) { r.start = o; }, setEnd() {} };
                    r.getClientRects = () => [box(true)];
                    r.getBoundingClientRect = () => box(r.start >= $firstVisible);
                    return r;
                }
            };
            console.log(${ChapterSentenceExtractor.getTextAnchorScript()});
        """.trimIndent()
        val process = ProcessBuilder(node, "-").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(program) }
        val output = process.inputStream.bufferedReader().readText().trim()
        process.waitFor(30, TimeUnit.SECONDS)
        return output
    }

    private fun jsString(value: String): String =
        "\"" + value.map { "\\u" + it.code.toString(16).padStart(4, '0') }.joinToString("") + "\""
}
