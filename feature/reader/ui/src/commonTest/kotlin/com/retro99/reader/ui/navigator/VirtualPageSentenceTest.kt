package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * On a two-column page (a tablet sideways) with an odd number of columns, Readium appends
 * `<div id="readium-virtual-page"><span>&#8203;</span></div>` to the chapter. The reader's
 * script read that zero-width space as one more sentence, so "Anchor Test Book Long" ch. 2
 * had 1842 sentences on the Lenovo against 1841 prepared, and the whole prepared chapter
 * played live (2026-10-16).
 */
class VirtualPageSentenceTest {

    private val xhtml = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>""")
        append("""<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter 2</title></head><body><h1>Chapter 2</h1>""")
        for (p in 1..40) {
            append("<p>")
            for (s in 1..45) append("Chapter 2 paragraph $p sentence $s goes on. ")
            append("<em>Chapter 2 paragraph $p ends here.</em></p>")
        }
        append("</body></html>")
    }

    /** The script's result as the Lenovo's WebView returned it: every sentence, then the filler page. */
    private fun readerResult(texts: List<String>): String {
        val items = (texts + "​").mapIndexed { index, text ->
            val encoded = encode(text)
            """{"id":"parrot-sentence-$index","t":"$encoded","start":null,"r":"$encoded"}"""
        }
        return """{"status":"success","sentences":[${items.joinToString(",")}]}"""
    }

    private fun encode(text: String): String = text.encodeToByteArray().joinToString("") { byte ->
        val char = byte.toInt().toChar()
        if (byte >= 0 && char.isLetterOrDigit()) char.toString() else "%" + (byte.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
    }

    @Test
    fun `the two-column filler page is not a sentence so prepared audio still matches`() {
        val prepared = headlessChapterSentenceTexts(xhtml)
        assertEquals(1841, prepared.size)

        val reader = ChapterSentenceExtractor.parseResult(readerResult(prepared)).map { it.text }

        assertEquals(prepared, reader)
    }
}
