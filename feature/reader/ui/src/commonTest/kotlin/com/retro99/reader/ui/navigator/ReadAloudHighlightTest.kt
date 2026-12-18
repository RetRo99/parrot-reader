package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which sentence is lit, from the read-aloud state alone (instant highlight). */
class ReadAloudHighlightTest {

    private fun sentence(id: String) = LocatorState(
        href = "c1.xhtml", type = "application/xhtml+xml", title = null,
        progression = null, position = null, totalProgression = null, fragments = listOf(id),
    )

    private fun ReadAloudHighlight.litId() = highlighted()?.fragments?.firstOrNull()

    @Test
    fun `idle lights nothing`() {
        assertNull(ReadAloudHighlight.Idle().litId())
    }

    @Test
    fun `idle lights the sentence it holds`() {
        assertEquals("s1", ReadAloudHighlight.Idle(sentence("s1")).litId())
    }

    @Test
    fun `a double tap lights its sentence while the voice loads`() {
        val state = ReadAloudHighlight.Idle().sentenceTapped(sentence("s2"), lit = null)

        assertEquals("s2", state.litId())
    }

    @Test
    fun `a second double tap while loading moves the light to the new sentence`() {
        val state = ReadAloudHighlight.Idle().sentenceTapped(sentence("s2"), lit = null).sentenceTapped(sentence("s5"), lit = null)

        assertEquals("s5", state.litId())
    }

    @Test
    fun `playing lights the playing sentence`() {
        val state = ReadAloudHighlight.Idle().sentenceTapped(sentence("s2"), lit = null).sentenceStarted(sentence("s2"), startPending = true)

        assertEquals("s2", state.litId())
    }

    @Test
    fun `the playing sentence replaces a tapped one when the voice starts elsewhere`() {
        val state = ReadAloudHighlight.Idle().sentenceTapped(sentence("s2"), lit = null).sentenceStarted(sentence("s3"), startPending = false)

        assertEquals("s3", state.litId())
    }

    @Test
    fun `a start that fails while loading takes the light off`() {
        val state = ReadAloudHighlight.Idle().sentenceTapped(sentence("s2"), lit = null).startFailed(held = null)

        assertNull(state.litId())
        assertEquals(ReadAloudHighlight.Failed(null), state)
    }

    @Test
    fun `a start cancelled while loading takes the light off`() {
        val state = ReadAloudHighlight.Idle().sentenceTapped(sentence("s2"), lit = null).startCancelled()

        assertNull(state.litId())
        assertEquals(ReadAloudHighlight.Cancelled(null), state)
    }

    @Test
    fun `a failure after a second double tap gives back what the voice holds`() {
        val playing = ReadAloudHighlight.Playing(sentence("s1"))
        val state = playing.sentenceTapped(sentence("s2"), lit = null).sentenceTapped(sentence("s4"), lit = null).startFailed(held = sentence("s1"))

        assertEquals("s1", state.litId())
    }

    @Test
    fun `a cancel while another sentence was playing gives back the playing sentence`() {
        val state = ReadAloudHighlight.Playing(sentence("s1")).sentenceTapped(sentence("s2"), lit = sentence("s1")).startCancelled()

        assertEquals("s1", state.litId())
    }

    @Test
    fun `a failure or cancel with no start loading changes nothing`() {
        val playing = ReadAloudHighlight.Playing(sentence("s1"))

        assertEquals(playing, playing.startFailed(held = null))
        assertEquals(playing, playing.startCancelled())
    }

    @Test
    fun `a second double tap keeps the light the first one found for a cancel`() {
        val state = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s2"), lit = sentence("s1")).sentenceTapped(sentence("s4"), lit = sentence("s2")).startCancelled()

        assertEquals("s1", state.litId())
    }

    @Test
    fun `a double tap after a failure starts from what the failure left lit`() {
        val failed = ReadAloudHighlight.Playing(sentence("s1")).sentenceTapped(sentence("s2"), lit = null).startFailed(held = sentence("s1"))
        val tapped = failed.sentenceTapped(sentence("s3"), lit = sentence("s1"))

        assertEquals("s3", tapped.litId())
        assertEquals("s1", tapped.startCancelled().litId())
    }

    @Test
    fun `the sentence the old voice moves on to while loading is not lit`() {
        val loading = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s9"), lit = sentence("s1"))

        assertFalse(loading.drawsStarted(sentence("s2"), startPending = true), "the page would flash the old sentence")
        assertEquals("s9", loading.sentenceStarted(sentence("s2"), startPending = true).litId())
        assertTrue(loading.sentenceStarted(sentence("s2"), startPending = true) is ReadAloudHighlight.Loading, "the start of another sentence ended the loading")
    }

    @Test
    fun `the tapped sentence starting while loading is lit and plays`() {
        val loading = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s9"), lit = sentence("s1"))

        assertTrue(loading.drawsStarted(sentence("s9"), startPending = true))
        assertTrue(loading.sentenceStarted(sentence("s9"), startPending = true) is ReadAloudHighlight.Playing)
    }

    @Test
    fun `once the start is over the sentence the voice reads is lit even if it is not the tapped one`() {
        val loading = ReadAloudHighlight.Idle().sentenceTapped(sentence("s9"), lit = null)

        assertTrue(loading.drawsStarted(sentence("s2"), startPending = false))
    }

    @Test
    fun `a sentence started with no tap loading is lit`() {
        assertTrue(ReadAloudHighlight.Idle().drawsStarted(sentence("s2"), startPending = true))
        assertTrue(ReadAloudHighlight.Playing(sentence("s1")).drawsStarted(sentence("s2"), startPending = true))
    }

    @Test
    fun `a page that left the chapter takes the early light off and gives nothing back`() {
        val loading = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s9"), lit = sentence("s1"))

        val moved = loading.pageMoved(pageHref = "c2.xhtml", tappedOnPage = false)

        assertNull(moved.litId())
        assertNull(moved.startCancelled().litId(), "a cancel brought back a light from a chapter the reader left")
    }

    @Test
    fun `a page turn inside the chapter that leaves the tapped sentence off the page takes the light off`() {
        val loading = ReadAloudHighlight.Idle().sentenceTapped(sentence("s9"), lit = null)

        assertNull(loading.pageMoved(pageHref = "c1.xhtml", tappedOnPage = false).litId())
    }

    @Test
    fun `a page that still shows the tapped sentence keeps its light`() {
        val loading = ReadAloudHighlight.Idle().sentenceTapped(sentence("s9"), lit = null)

        assertEquals("s9", loading.pageMoved(pageHref = "c1.xhtml", tappedOnPage = true).litId())
    }

    @Test
    fun `a page move while nothing is loading changes nothing`() {
        val playing = ReadAloudHighlight.Playing(sentence("s1"))

        assertEquals(playing, playing.pageMoved(pageHref = "c2.xhtml", tappedOnPage = false))
    }

    @Test
    fun `a page that left the chapter after a cancel takes the light the cancel gave back off`() {
        val cancelled = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s9"), lit = sentence("s1")).startCancelled()
        assertEquals("s1", cancelled.litId(), "precondition: the cancel gives back what was lit")

        assertNull(cancelled.pageMoved(pageHref = "c2.xhtml", tappedOnPage = false).litId(), "a light from the first chapter stayed on chapter two")
    }

    @Test
    fun `a page that left the chapter after a failure takes the held light off`() {
        val failed = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s9"), lit = sentence("s1")).startFailed(sentence("s1"))

        assertNull(failed.pageMoved(pageHref = "c2.xhtml", tappedOnPage = false).litId())
    }

    @Test
    fun `a page turn inside the chapter after a cancel keeps what the cancel gave back`() {
        val cancelled = ReadAloudHighlight.Idle(sentence("s1")).sentenceTapped(sentence("s9"), lit = sentence("s1")).startCancelled()

        assertEquals("s1", cancelled.pageMoved(pageHref = "c1.xhtml", tappedOnPage = false).litId())
    }

    private fun lights(shown: MutableList<String?>) = TappedSentenceHighlight { locator, _ ->
        shown += locator?.fragments?.firstOrNull()
    }

    @Test
    fun `a tap handled after the voice already started that sentence leaves it playing and not loading`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        assertTrue(highlight.started(sentence("s9"), startPending = false))

        highlight.tapped(sentence("s9"), lit = null) // the tap's launch ran late
        highlight.cancelled(pageHref = "c1.xhtml") // a pause: a loading state would give back the light from before the tap

        assertEquals(listOf<String?>("s9"), shown, "a cancel after a late tap took the voice's light off: $shown")
    }

    @Test
    fun `a page move that arrives after the cancel takes the light the cancel gave back off`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        highlight.tapped(sentence("s9"), lit = sentence("s1"))
        highlight.cancelled(pageHref = "c1.xhtml")

        highlight.pageMoved("c2.xhtml") { false }

        assertEquals(listOf("s9", "s1", null), shown, "the cancel's light stayed on the page the reader moved to")
    }

    @Test
    fun `a cancel that arrives while the page report is still on its way gives back nothing on the new page`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        highlight.tapped(sentence("s9"), lit = sentence("s1"))

        highlight.cancelled(pageHref = "c2.xhtml") // the reader is on chapter two already; its page report is queued behind this
        highlight.pageMoved("c2.xhtml") { false }

        assertEquals(listOf("s9", null), shown, "the light of chapter one was drawn on chapter two for a moment")
    }

    @Test
    fun `a failure that arrives while the page report is still on its way gives back nothing on the new page`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        highlight.tapped(sentence("s9"), lit = sentence("s1"))

        highlight.failed(held = sentence("s1"), pageHref = "c2.xhtml")
        highlight.pageMoved("c2.xhtml") { false }

        assertEquals(listOf("s9", null), shown)
    }

    @Test
    fun `a cancel on the page the tap came from gives back what was lit`() = runTest {
        val shown = mutableListOf<Pair<String?, Boolean>>()
        val highlight = TappedSentenceHighlight { locator, restoreHeld ->
            shown += locator?.fragments?.firstOrNull() to restoreHeld
        }
        highlight.tapped(sentence("s9"), lit = sentence("s1"))

        highlight.cancelled(pageHref = "c1.xhtml")

        assertEquals(listOf<Pair<String?, Boolean>>("s9" to false, "s1" to true), shown)
    }

    @Test
    fun `race - the voice starting the tapped sentence after the tap leaves it lit`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        highlight.tapped(sentence("s9"), lit = sentence("s1"))

        val draws = highlight.started(sentence("s9"), startPending = true)

        assertTrue(draws)
        assertEquals(listOf<String?>("s9"), shown, "the early light was drawn again or taken off at the start")
        highlight.cancelled() // late: nothing is loading any more
        highlight.failed(held = null)
        assertEquals(listOf<String?>("s9"), shown, "a late cancel or failure took off the playing sentence")
    }

    @Test
    fun `race - the voice starting before the tap is handled still ends with the voice's sentences lit`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)

        assertTrue(highlight.started(sentence("s9"), startPending = true))
        highlight.tapped(sentence("s9"), lit = sentence("s1"))
        assertEquals(listOf<String?>("s9"), shown)

        assertTrue(highlight.started(sentence("s10"), startPending = false), "the sentence after the tapped one was not drawn")
        highlight.pageMoved("c1.xhtml") { true }
        assertEquals(listOf<String?>("s9"), shown, "a page report took the light off")
    }

    @Test
    fun `race - a start that never comes takes the early light off and nothing lights later`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        highlight.tapped(sentence("s9"), lit = null)

        highlight.failed(held = null, pageHref = "c1.xhtml")
        highlight.cancelled(pageHref = "c1.xhtml") // a second ending of the same start

        assertEquals(listOf("s9", null), shown, "the light ended in the wrong state: $shown")
    }

    @Test
    fun `race - an old sentence started while loading is not drawn and the tapped one that follows is`() = runTest {
        val shown = mutableListOf<String?>()
        val highlight = lights(shown)
        highlight.tapped(sentence("s9"), lit = sentence("s1"))

        assertFalse(highlight.started(sentence("s2"), startPending = true))
        assertTrue(highlight.started(sentence("s9"), startPending = true))

        assertEquals(listOf<String?>("s9"), shown)
    }
}
