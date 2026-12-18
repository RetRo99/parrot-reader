package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsSentence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class TtsChapterJumpTest {
    private val sentences = listOf("s0", "s1", "s2", "s3").mapIndexed { index, id ->
        TtsSentence(index = index, elementId = id, text = id)
    }

    @Test
    fun `chapter that is a whole file starts at its first sentence`() = runTest {
        val start = chapterJumpStartIndex(
            chapterHref = "chapter2.xhtml",
            sentences = sentences,
            firstSentenceFrom = { error("no anchor to resolve") },
            fallback = { error("no fallback needed") },
        )
        assertEquals(0, start)
    }

    @Test
    fun `chapter that starts inside a file starts at the first sentence after its heading`() = runTest {
        var asked: String? = null
        val start = chapterJumpStartIndex(
            chapterHref = "part1.xhtml#chapter3",
            sentences = sentences,
            firstSentenceFrom = { anchor -> asked = anchor; "s2" },
            fallback = { 0 },
        )
        assertEquals("chapter3", asked)
        assertEquals(2, start)
    }

    @Test
    fun `heading the page cannot place falls back to the first sentence on screen`() = runTest {
        val notFound = chapterJumpStartIndex("part1.xhtml#gone", sentences, { null }, { 3 })
        val unknownSentence = chapterJumpStartIndex("part1.xhtml#chapter3", sentences, { "other" }, { 3 })
        assertEquals(3, notFound)
        assertEquals(3, unknownSentence)
    }

    @Test
    fun `anchor script quotes the anchor id`() {
        val script = firstSentenceFromAnchorScript("a\"b")
        // toc-fallback: the id goes through the anchor finder, which tries getElementById first
        assertEquals(true, script.contains("})(\"a\\\"b\")"))
        assertEquals(true, script.contains("document.getElementById(id)"))
    }

    @Test
    fun `a paged only anchor read refuses vertical geometry before measuring`() {
        val guard = "if (!paged) return null;"
        val pagedScript = anchorPageStartsScript(listOf("iv"), pagedOnly = true)
        assertEquals(true, pagedScript.contains(guard))
        assertEquals(false, anchorPageStartsScript(listOf("iv")).contains(guard))
    }

    @Test
    fun `anchor page starts are read from a quoted or plain answer`() {
        assertEquals(mapOf("iv" to 0.25), parseAnchorPageStarts("\"{\\\"iv\\\":0.25}\""))
        assertEquals(mapOf("iv" to 0.5, "v" to 1.0), parseAnchorPageStarts("{\"iv\":0.5,\"v\":1}"))
        assertEquals(null, parseAnchorPageStarts("null"))
        assertEquals(null, parseAnchorPageStarts("not json"))
    }
}
