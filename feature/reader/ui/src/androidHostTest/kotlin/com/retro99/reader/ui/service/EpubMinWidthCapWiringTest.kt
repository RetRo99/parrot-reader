package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertTrue

class EpubMinWidthCapWiringTest {
    @Test
    fun `a chapter through normalizeEpubChapter comes out capped`() {
        val chapter = """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><style>.chapter{max-width:42em;min-width:32em}</style></head><body><div class="chapter"><p>Text</p></div></body></html>"""
        val out = normalizeEpubChapter(chapter.toByteArray()).toString(Charsets.UTF_8)
        assertTrue("min-width:min(32em, 100%)" in out, out)
    }
}
