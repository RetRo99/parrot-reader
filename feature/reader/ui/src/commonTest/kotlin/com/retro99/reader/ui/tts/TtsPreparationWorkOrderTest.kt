package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * "Start from here": the preparation job prepares from the sentence being read to the end
 * of the chapter, then wraps round and fills in the beginning.
 *
 * The manifest's sentence order stays canonical — first sentence to last — so only this
 * order of work changes, and it is a function of the total and the start alone. That is
 * what lets a job resume after a cancel or an app kill without storing anything new: the
 * same order is recomputed, and the sentences already in the store are skipped.
 */
class TtsPreparationWorkOrderTest {

    @Test fun `a start in the middle goes to the end first - then wraps to the beginning`() {
        assertEquals(
            listOf(3, 4, 5, 6, 0, 1, 2),
            preparationWorkOrder(total = 7, startSentenceIndex = 3),
        )
    }

    @Test fun `a start at zero is exactly today's order`() {
        assertEquals(
            listOf(0, 1, 2, 3, 4),
            preparationWorkOrder(total = 5, startSentenceIndex = 0),
        )
    }

    @Test fun `every sentence appears exactly once - whatever the start`() {
        for (start in 0 until 40) {
            val order = preparationWorkOrder(total = 40, startSentenceIndex = start)
            assertEquals(40, order.size, "start $start visits every sentence")
            assertEquals((0 until 40).toSet(), order.toSet(), "start $start visits each one once")
        }
    }

    @Test fun `the last sentence wraps to the whole beginning`() {
        assertEquals(
            listOf(4, 0, 1, 2, 3),
            preparationWorkOrder(total = 5, startSentenceIndex = 4),
        )
    }

    @Test fun `a start past the end is clamped to the last sentence`() {
        // The chapter on screen can have been replaced between the press and the freeze.
        assertEquals(
            listOf(4, 0, 1, 2, 3),
            preparationWorkOrder(total = 5, startSentenceIndex = 99),
        )
    }

    @Test fun `a negative start is clamped to the first sentence`() {
        assertEquals(
            listOf(0, 1, 2),
            preparationWorkOrder(total = 3, startSentenceIndex = -4),
        )
    }

    @Test fun `an empty chapter has no work`() {
        assertEquals(emptyList(), preparationWorkOrder(total = 0, startSentenceIndex = 0))
        assertEquals(emptyList(), preparationWorkOrder(total = 0, startSentenceIndex = 5))
    }

    @Test fun `a one-sentence chapter is one step`() {
        assertEquals(listOf(0), preparationWorkOrder(total = 1, startSentenceIndex = 0))
    }

    // --- the forward frontier, which the design's first bar note counts -------------------

    @Test fun `the frontier is the start until the forward pass ends`() {
        // "Ready to sentence <n> of <total>": n climbs from the start towards the end.
        assertEquals(136, preparationForwardFrontier(total = 300, startSentenceIndex = 136, step = 0))
        assertEquals(137, preparationForwardFrontier(total = 300, startSentenceIndex = 136, step = 1))
        assertEquals(226, preparationForwardFrontier(total = 300, startSentenceIndex = 136, step = 90))
    }

    @Test fun `the frontier stops at the total once the wrap begins`() {
        assertEquals(300, preparationForwardFrontier(total = 300, startSentenceIndex = 136, step = 164))
        assertEquals(300, preparationForwardFrontier(total = 300, startSentenceIndex = 136, step = 200))
        assertEquals(300, preparationForwardFrontier(total = 300, startSentenceIndex = 136, step = 300))
    }

    @Test fun `a chapter prepared from the front has a frontier that is its count`() {
        assertEquals(42, preparationForwardFrontier(total = 300, startSentenceIndex = 0, step = 42))
        assertEquals(300, preparationForwardFrontier(total = 300, startSentenceIndex = 0, step = 300))
    }

    // --- where the start comes from -------------------------------------------------------

    @Test fun `read-aloud's own sentence is the start - when it is reading this chapter`() {
        assertEquals(
            136,
            preparationStartIndex(
                chapterHref = "c6.xhtml",
                engineChapterHref = "c6.xhtml",
                engineSentenceIndex = 136,
                visibleSentenceIndex = 4,
            ),
        )
    }

    @Test fun `the visible sentence is the start when read-aloud is on another chapter`() {
        // The engine's index belongs to the chapter it loaded, and using it here would
        // prepare from a sentence number that means nothing in this chapter.
        assertEquals(
            4,
            preparationStartIndex(
                chapterHref = "c6.xhtml",
                engineChapterHref = "c4.xhtml",
                engineSentenceIndex = 136,
                visibleSentenceIndex = 4,
            ),
        )
    }

    @Test fun `the visible sentence is the start when read-aloud is not running`() {
        assertEquals(
            4,
            preparationStartIndex(
                chapterHref = "c6.xhtml",
                engineChapterHref = null,
                engineSentenceIndex = null,
                visibleSentenceIndex = 4,
            ),
        )
    }

    @Test fun `the beginning is the start when nothing says otherwise`() {
        assertEquals(
            0,
            preparationStartIndex(
                chapterHref = "c6.xhtml",
                engineChapterHref = null,
                engineSentenceIndex = null,
                visibleSentenceIndex = null,
            ),
        )
    }

    @Test fun `a negative index from either source is the beginning`() {
        assertEquals(
            0,
            preparationStartIndex("c6.xhtml", "c6.xhtml", engineSentenceIndex = -1, visibleSentenceIndex = 9),
        )
        assertEquals(
            0,
            preparationStartIndex("c6.xhtml", null, engineSentenceIndex = null, visibleSentenceIndex = -1),
        )
    }

    @Test fun `the wrap has begun only once the forward pass is over`() {
        assertEquals(false, preparationHasWrapped(total = 300, startSentenceIndex = 136, step = 163))
        assertEquals(true, preparationHasWrapped(total = 300, startSentenceIndex = 136, step = 164))
        // A chapter prepared from the front never wraps: there is nothing to come back to.
        assertEquals(false, preparationHasWrapped(total = 300, startSentenceIndex = 0, step = 300))
    }
}
