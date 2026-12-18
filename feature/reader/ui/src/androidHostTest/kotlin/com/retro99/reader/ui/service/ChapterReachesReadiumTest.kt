package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertTrue

/** QA-BUG-0174 on Android: the normaliser Readium gets chapters through puts the chapter's direction on them. */
class ChapterReachesReadiumTest {
    @Test
    fun `a chapter reaches Readium with its direction`() {
        val html = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" dir="rtl" xml:lang="he"><head><title>t</title></head><body><p>x</p></body></html>"""
        val out = normalizeEpubChapter(html.toByteArray()).toString(Charsets.UTF_8)
        assertTrue("parrot-chapter-direction" in out)
    }
}
