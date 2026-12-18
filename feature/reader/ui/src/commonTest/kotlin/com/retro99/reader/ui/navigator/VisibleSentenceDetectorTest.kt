package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Where Listen starts on the page shown (RA-9, audit B1). */
class VisibleSentenceDetectorTest {

    @Test
    fun `a page in the middle of a paragraph starts at the sentence carried over onto it`() {
        // The only sentence on the page began on the page before; its later lines are here.
        val json = """{"status":"found","columnWidth":400,"candidates":[{"id":"s7","left":20,"top":12}],"nextId":"s8"}"""
        assertEquals("s7", VisibleSentenceDetector.parseResult(json))
    }

    @Test
    fun `a sentence whose first line is on the previous page comes before the next one that starts here`() {
        val json = """{"status":"found","columnWidth":400,"candidates":[
            {"id":"s7","left":20,"top":12},
            {"id":"s8","left":180,"top":60}
        ],"nextId":null}"""
        assertEquals("s7", VisibleSentenceDetector.parseResult(json))
    }

    @Test
    fun `a two-page spread starts in the left column even when the right column starts higher`() {
        val json = """{"status":"found","columnWidth":400,"candidates":[
            {"id":"s20","left":430,"top":8},
            {"id":"s12","left":30,"top":40},
            {"id":"s13","left":30,"top":90}
        ],"nextId":null}"""
        assertEquals("s12", VisibleSentenceDetector.parseResult(json))
    }

    @Test
    fun `an image page starts at the first sentence after it - never at the chapter end`() {
        val json = """{"status":"found","columnWidth":400,"candidates":[],"nextId":"s31"}"""
        assertEquals("s31", VisibleSentenceDetector.parseResult(json))
        assertNull(VisibleSentenceDetector.parseResult(json, allowNext = false))
    }

    @Test
    fun `a page with nothing after it has no start`() {
        assertNull(VisibleSentenceDetector.parseResult("""{"status":"found","columnWidth":400,"candidates":[]}"""))
        assertNull(VisibleSentenceDetector.parseResult("""{"status":"not_found"}"""))
    }
}
