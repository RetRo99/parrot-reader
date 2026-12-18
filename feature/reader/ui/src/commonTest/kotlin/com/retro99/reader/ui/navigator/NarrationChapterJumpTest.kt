package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/**
 * The narration player's next and previous chapter buttons (audio-only view, web media keys).
 * In a Gutenberg EPUB several chapters share one file, so starting at the file's first narrated
 * sentence would replay the chapters before the one asked for.
 */
class NarrationChapterJumpTest {

    @Test
    fun `a chapter that is a whole file starts at the first narrated sentence of its file`() = runTest {
        assertEquals("", narrationChapterStartFragment("chapter2.xhtml") { error("no anchor to resolve") })
    }

    @Test
    fun `a chapter inside a file starts at the first narrated sentence after its anchor`() = runTest {
        var asked: String? = null
        val start = narrationChapterStartFragment("pg-2.htm.html#id0007") { anchor -> asked = anchor; "pg-2.htm.html-sentence40" }
        assertEquals("id0007", asked)
        assertEquals("pg-2.htm.html-sentence40", start)
    }

    @Test
    fun `an anchor that cannot be placed falls back to the first narrated sentence of the file`() = runTest {
        assertEquals("", narrationChapterStartFragment("pg-2.htm.html#id0007") { null })
    }
}
