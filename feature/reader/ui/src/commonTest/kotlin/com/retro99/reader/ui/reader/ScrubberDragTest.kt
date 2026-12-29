package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScrubberDragTest {
    private val order = listOf("front.xhtml", "c1.xhtml", "c2.xhtml", "c3.xhtml", "c4.xhtml")
    private val starts = listOf(0.0, 0.1, 0.3, 0.66, 0.9)
    private val nested = listOf(
        TocItemUiModel("front.xhtml", "Title page"),
        TocItemUiModel("c1.xhtml", "Book One: 1805"),
        TocItemUiModel("c1.xhtml#a", "Chapter I", level = 1),
        TocItemUiModel("c2.xhtml", "Chapter II", level = 1),
        TocItemUiModel("c3.xhtml", "Book Eleven: 1812"),
        TocItemUiModel("c4.xhtml", "Chapter XXIII", level = 1),
    )
    private val flat = listOf(
        TocItemUiModel("c1.xhtml", "Chapter I"),
        TocItemUiModel("c2.xhtml", "Chapter II"),
        TocItemUiModel("c4.xhtml", "Chapter IV"),
    )

    @Test
    fun `a chapter under a part names both`() {
        val index = buildScrubIndex(nested, order, starts)
        assertEquals(ScrubDestination("Chapter XXIII", "Book Eleven: 1812", 90), scrubDestination(0.9f, index))
    }

    @Test
    fun `a book without parts names the chapter only`() {
        val index = buildScrubIndex(flat, order, starts)
        assertEquals(ScrubDestination("Chapter II", null, 40), scrubDestination(0.4f, index))
    }

    @Test
    fun `a file without a Contents entry keeps the chapter before it`() {
        val index = buildScrubIndex(flat, order, starts)
        assertEquals(ScrubDestination("Chapter II", null, 66), scrubDestination(0.66f, index))
    }

    @Test
    fun `zero percent is the first file and one hundred the last`() {
        val index = buildScrubIndex(nested, order, starts)
        assertEquals(ScrubDestination("Title page", null, 0), scrubDestination(0f, index))
        assertEquals(100, scrubDestination(1f, index).percent)
        assertEquals("Chapter XXIII", scrubDestination(1f, index).chapter)
    }

    @Test
    fun `no chapter starts leaves only the percent`() {
        assertEquals(ScrubDestination(null, null, 66), scrubDestination(0.66f, buildScrubIndex(nested, order, emptyList())))
    }

    private fun tenPerChar(s: String) = s.length * 10

    @Test
    fun `a caption that fits is left alone`() {
        assertEquals("Book Eleven", fitCaption("Book Eleven", room = 110, widthOf = ::tenPerChar))
    }

    @Test
    fun `a caption too wide is cut with an ellipsis to the width left`() {
        val fit = fitCaption("Book Eleven: 1812 and a very long caption", room = 100, widthOf = ::tenPerChar)!!
        assertTrue(fit.endsWith("…"))
        assertTrue(tenPerChar(fit) <= 100)
        assertTrue(fit.length >= 8, "cut more than it had to: $fit")
    }

    @Test
    fun `a caption with no room at all is dropped and none stays none`() {
        assertNull(fitCaption("Book Eleven", room = 5, widthOf = ::tenPerChar))
        assertNull(fitCaption(null, room = 500, widthOf = ::tenPerChar))
    }

    @Test
    fun `audio times under an hour`() {
        val total = audioTotalMs(words = 9_000, speed = 1f)!! // 60 min at 150 wpm
        assertEquals(60 * 60_000L, total)
        val (elapsed, left) = audioTimes(0.5f, total)!!
        assertEquals(30 * 60_000L, elapsed)
        assertEquals(30 * 60_000L, left)
        assertEquals(0 to 38, hoursAndMinutes(38 * 60_000L + 59_000L))
    }

    @Test
    fun `audio times over ten hours`() {
        val total = (10 * 60 + 52) * 60_000L
        val (elapsed, left) = audioTimes(0.5f, total)!!
        assertEquals(total, elapsed + left)
        assertEquals(5 to 26, hoursAndMinutes(elapsed))
        assertEquals(5 to 26, hoursAndMinutes(left))
        assertEquals(4 to 12, hoursAndMinutes((4 * 60 + 12) * 60_000L))
    }

    @Test
    fun `speed shortens the audio and no words means no line`() {
        assertEquals(30 * 60_000L, audioTotalMs(9_000, 2f))
        assertNull(audioTotalMs(null, 1f))
        assertNull(audioTimes(0.5f, null))
    }

    @Test
    fun `the bubble follows the thumb in the middle`() {
        val spot = bubbleSpot(thumbX = 200f, bubbleWidth = 120f, windowWidth = 400f)
        assertEquals(BubbleSpot(left = 140f, caret = 60f), spot)
    }

    @Test
    fun `the bubble keeps twelve inside the left edge and the caret stays on the thumb`() {
        val spot = bubbleSpot(thumbX = 30f, bubbleWidth = 160f, windowWidth = 360f)
        assertEquals(12f, spot.left)
        assertEquals(30f, spot.left + spot.caret)
    }

    @Test
    fun `the bubble keeps twelve inside the right edge and the caret stays on the thumb`() {
        val spot = bubbleSpot(thumbX = 330f, bubbleWidth = 160f, windowWidth = 360f)
        assertEquals(360f - 12f - 160f, spot.left)
        assertEquals(330f, spot.left + spot.caret)
    }

    @Test
    fun `a bubble as wide as a narrow screen sits at the margin`() {
        val spot = bubbleSpot(thumbX = 100f, bubbleWidth = 296f, windowWidth = 320f)
        assertEquals(12f, spot.left)
        assertEquals(100f, spot.left + spot.caret)
    }

    @Test
    fun `stepping a chapter moves to the next or previous start and stops at the ends`() {
        val index = buildScrubIndex(flat, order, starts)
        assertEquals(0.66f, index.stepChapter(0.4f, 1))
        assertEquals(0.3f, index.stepChapter(0.4f, -1))
        assertNull(index.stepChapter(0.95f, 1))
        assertNull(index.stepChapter(0.0f, -1))
    }

    @Test
    fun `minus from inside a chapter goes to the start of that chapter first`() {
        val index = buildScrubIndex(flat, order, starts)
        assertEquals(0.3f, index.stepChapter(0.4f, -1)) // inside chapter II: its own start, not chapter I
        assertEquals(0.1f, index.stepChapter(0.3f, -1)) // at the start: the one before
        assertEquals(0.0f, index.stepChapter(0.05f, -1)) // inside the first file: its start
        assertNull(index.stepChapter(0.0f, -1))
    }

    @Test
    fun `plus from inside a chapter still goes to the next start`() {
        assertEquals(0.66f, buildScrubIndex(flat, order, starts).stepChapter(0.4f, 1))
    }

    // Window 360 wide, slider spans 4..356 (thumb inset 10): thumb x = 14 + f * 332. Bubble 160 wide, 60 tall.
    private fun thumbX(f: Float) = 14f + f * 332f

    @Test
    fun `with the player showing the bubble sits eight above the player at every thumb place`() {
        for (f in listOf(0f, 0.04f, 0.5f, 0.96f, 1f)) {
            assertEquals(400f - 8f - 60f, bubbleTop(scrubberTop = 500f, playerTop = 400f, bubbleHeight = 60f, gapToScrubber = 28f, gapToPlayer = 8f), "f=$f")
            val spot = bubbleSpot(thumbX(f), 160f, 360f)
            assertEquals(thumbX(f), spot.left + spot.caret, "caret on thumb at $f")
            assertTrue(spot.left >= 12f && spot.left + 160f <= 348f, "inset at $f")
        }
    }

    @Test
    fun `without the player the bubble keeps its gap above the scrubber`() {
        assertEquals(500f - 28f - 60f, bubbleTop(500f, null, 60f, 28f, 8f))
    }

    @Test
    fun `the bubble stays centred on a mid thumb and clamps at both ends on a narrow screen`() {
        assertEquals(thumbX(0.5f) - 80f, bubbleSpot(thumbX(0.5f), 160f, 360f).left)
        assertEquals(12f, bubbleSpot(thumbX(0f), 160f, 360f).left)
        assertEquals(360f - 12f - 160f, bubbleSpot(thumbX(1f), 160f, 360f).left)
        assertEquals(12f, bubbleSpot(thumbX(0.96f), 296f, 320f).left)
    }
}
