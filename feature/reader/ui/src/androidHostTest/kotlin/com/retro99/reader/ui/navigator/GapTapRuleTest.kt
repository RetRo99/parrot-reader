package com.retro99.reader.ui.navigator

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The rule that gives a double tap in the gap between two lines to the nearest sentence, run in node on the real tap
 * script (QA-BUG-0690). The rule takes numbers and flags only, so no page is needed. A tap on a
 * margin, an image, a link or blank space must not start reading. Skipped where node is not installed, failed on CI
 * ([runInNode]). Not ported to Kotlin: a copy of the rule would be tested, not the script the page runs.
 */
class GapTapRuleTest {

    // One paragraph at x 10..210, y 0..100: sentence A on lines 0..20 and 30..50, B on line 60..80 (a 10 px gap between lines).
    private val lineA1 = "{left:10,top:0,right:210,bottom:20}"
    private val lineA2 = "{left:10,top:30,right:100,bottom:50}"
    private val lineB1 = "{left:100,top:30,right:210,bottom:50}"
    private val lineB2 = "{left:10,top:60,right:210,bottom:80}"
    private val twoSentences = "[{id:'A',rects:[$lineA1,$lineA2]},{id:'B',rects:[$lineB1,$lineB2]}]"

    @Test
    fun `a tap in the gap between two lines is the sentence of the nearest line`() {
        assertEquals("A", gap("x:50,y:24,candidates:$twoSentences"))
        assertEquals("B", gap("x:50,y:56,candidates:$twoSentences"))
    }

    @Test
    fun `a tap on the margin outside the text block starts nothing`() {
        assertEquals("", gap("x:4,y:24,candidates:$twoSentences"))
        assertEquals("", gap("x:250,y:24,candidates:$twoSentences"))
    }

    @Test
    fun `a tap on an image or a link starts nothing`() {
        assertEquals("", gap("x:50,y:24,blocked:true,candidates:$twoSentences"))
    }

    @Test
    fun `a tap in blank space far from any line starts nothing`() {
        assertEquals("", gap("x:50,y:150,block:{left:10,top:0,right:210,bottom:300},candidates:$twoSentences,maxGap:20"))
    }

    @Test
    fun `a tap on a box that holds other blocks - the space between paragraphs - starts nothing`() {
        assertEquals("", gap("x:50,y:24,container:true,candidates:$twoSentences"))
    }

    @Test
    fun `two taps near a sentence boundary give one sentence`() {
        // Under the line, 4 px below it, A ends and B begins at x 100. The first tap is a hair nearer A's end, the second
        // a hair nearer B's start: one gesture, so one sentence.
        val first = "x:99,y:54,candidates:$twoSentences"
        val second = "x:101,y:54,candidates:$twoSentences,previous:{id:'A',at:900},now:1100"
        assertEquals("A", gap(first))
        assertEquals("A", gap(second))
        // Without the first tap it is B's, so the tolerance is what keeps them together.
        assertEquals("B", gap("x:101,y:54,candidates:$twoSentences"))
    }

    @Test
    fun `a boundary tolerance does not pull a tap to a sentence that is far`() {
        assertEquals("B", gap("x:50,y:70,candidates:$twoSentences,previous:{id:'A',at:900},now:1100"))
    }

    @Test
    fun `an earlier tap long ago does not count`() {
        assertEquals("B", gap("x:101,y:54,candidates:$twoSentences,previous:{id:'A',at:0},now:5000"))
    }

    @Test
    fun `a tap between the lines of a media overlay book goes to its sentence`() {
        // Media overlay books carry their own sentence elements (id "chapter.xhtml-sentenceN"), not Parrot's spans.
        val program = """
            globalThis.window = {};
            let handler = null, tapped = null;
            const sentence = { id: 'ch1.xhtml-sentence3', getClientRects: () => [{ left: 10, top: 0, right: 210, bottom: 20, height: 20 }] };
            const block = {
                textContent: 'Some text',
                getBoundingClientRect: () => ({ left: 10, top: 0, right: 210, bottom: 100 }),
                querySelector: () => null,
                querySelectorAll: (sel) => sel.split(',').map((s) => s.trim()).includes('[id*=".xhtml-sentence"]') ? [sentence] : [],
            };
            const target = { id: '', parentElement: null, closest: (sel) => sel === '.parrot-sentence' || sel.startsWith('a,') ? null : block };
            globalThis.document = { addEventListener(type, h) { handler = h; }, getElementById: (id) => (id === sentence.id ? sentence : null), body: {} };
            globalThis.getComputedStyle = () => ({ lineHeight: '20px' });
            globalThis.SentenceTap = { onTap(id) { tapped = id; } };
            ${DoubleTapDetector.getTapDetectionScript()};
            handler({ target: target, clientX: 50, clientY: 24 });
            console.log(tapped);
        """.trimIndent()
        assertEquals("ch1.xhtml-sentence3", runInNode(program))
    }

    @Test
    fun `a double tap on blank space below the text of a marked page names no element`() {
        // S24, 2026-11-15: a tap under the last line of Pride and Prejudice chapter IX landed on the chapter's own
        // <section id="chapter-9">; the id walk (meant for media overlay sentences) reported it, and the start that
        // followed failed and stopped the reading ("Couldn't start narration").
        val program = """
            globalThis.window = {};
            let handler = null, tapped = null;
            const section = { id: 'chapter-9', parentElement: null, closest: () => null };
            globalThis.document = {
                addEventListener(type, h) { handler = h; },
                querySelector: (sel) => (sel === '.parrot-sentence' ? {} : null),
                getElementById: () => null,
                body: {},
            };
            globalThis.SentenceTap = { onTap(id) { tapped = id; } };
            ${DoubleTapDetector.getTapDetectionScript()};
            handler({ target: section, clientX: 540, clientY: 1880 });
            console.log(JSON.stringify(tapped));
        """.trimIndent()
        assertEquals("\"\"", runInNode(program))
    }

    @Test
    fun `a double tap on blank space of a media overlay page names no element`() {
        // 2026-12-10 user report book: overlay sentences are spans with ids like mo-6-216-3, no Parrot spans. A double tap
        // under the last line landed on <section id="chapter009">; the id walk reported it and narration restarted the chapter.
        val program = """
            globalThis.window = {};
            let handler = null, tapped = null;
            const section = { id: 'chapter009', parentElement: null, closest: () => null, querySelector: (sel) => (sel.includes('p') ? {} : null) };
            globalThis.document = {
                addEventListener(type, h) { handler = h; },
                querySelector: () => null,
                getElementById: () => null,
                body: {},
            };
            globalThis.SentenceTap = { onTap(id) { tapped = id; } };
            ${DoubleTapDetector.getTapDetectionScript()};
            handler({ target: section, clientX: 540, clientY: 1880 });
            console.log(JSON.stringify(tapped));
        """.trimIndent()
        assertEquals("\"\"", runInNode(program))
    }

    @Test
    fun `a tap between the lines of a media overlay book with its own ids goes to the nearest sentence`() {
        // Overlay sentence spans named by the book (mo-7-4-2), not "-sentence": the gap rule takes the block's id'd leaves.
        val program = """
            globalThis.window = {};
            let handler = null, tapped = null;
            const sentence = { id: 'mo-7-4-2', querySelector: () => null, getClientRects: () => [{ left: 10, top: 0, right: 210, bottom: 20, height: 20 }] };
            const block = {
                textContent: 'Some text',
                getBoundingClientRect: () => ({ left: 10, top: 0, right: 210, bottom: 100 }),
                querySelector: () => null,
                querySelectorAll: (sel) => (sel === '[id]' ? [sentence] : []),
            };
            const target = { id: '', parentElement: null, closest: (sel) => sel === '.parrot-sentence' || sel.startsWith('a,') ? null : block };
            globalThis.document = { addEventListener(type, h) { handler = h; }, querySelector: () => null, getElementById: (id) => (id === sentence.id ? sentence : null), body: {} };
            globalThis.getComputedStyle = () => ({ lineHeight: '20px' });
            globalThis.SentenceTap = { onTap(id) { tapped = id; } };
            ${DoubleTapDetector.getTapDetectionScript()};
            handler({ target: target, clientX: 50, clientY: 24 });
            console.log(tapped);
        """.trimIndent()
        assertEquals("mo-7-4-2", runInNode(program))
    }

    private fun gap(fields: String): String {
        val program = """
            globalThis.window = {};
            globalThis.document = { addEventListener() {} };
            ${DoubleTapDetector.getTapDetectionScript()};
            const input = Object.assign(
                { block: { left: 10, top: 0, right: 210, bottom: 100 }, blocked: false, container: false, maxGap: 30, tolerance: 4, previous: null, now: 0 },
                { $fields },
            );
            console.log(window.__parrotGapTap(input));
        """.trimIndent()
        return runInNode(program)
    }
}
