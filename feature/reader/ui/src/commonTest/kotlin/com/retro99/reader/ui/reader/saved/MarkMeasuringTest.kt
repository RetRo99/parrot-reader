package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.navigator.PageMark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The run that measures marks (highlights and search hits): what it must not do after it was stopped or while it waits. */
class MarkMeasuringTest {
    private fun mark(id: String, href: String) = PageMark(id = id, href = href, quote = "twice", tappable = true, progression = 0.7)
    // Not backgroundScope: advanceUntilIdle does not wait for the tasks of that one.
    private fun TestScope.measuringScope() = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
    private val marks = listOf(mark("a", "ch1.xhtml"), mark("b", "ch2.xhtml"))

    @Test
    fun `a retry that was pending when the run was stopped draws nothing`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = emptyMap())
        var applied = 0
        val measuring = MarkMeasuring(measuringScope(), MarkSelectors())
        measuring.start(marks, controller, shown = { "ch1.xhtml" }) { applied++ }
        runCurrent()
        val afterFirst = applied // the shown chapter's path
        launch { delay(200); controller.loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)")) }
        advanceTimeBy(100)

        measuring.cancel()
        advanceUntilIdle()

        assertEquals(afterFirst, applied)
    }

    @Test
    fun `nothing is applied once the marks are no longer current`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap())
        var applied = 0
        var current = true
        MarkMeasuring(measuringScope(), MarkSelectors()).start(marks, controller, shown = { "ch1.xhtml" }, isCurrent = { current }) { applied++ }
        launch { delay(200); controller.loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)")) }
        advanceTimeBy(100)
        current = false

        advanceUntilIdle()

        assertEquals(0, applied)
    }

    @Test
    fun `the shown chapter is drawn without waiting for a neighbour that never answers`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = emptyMap()).also { it.hangNeighbours = setOf("ch2.xhtml") }
        var shownDrawnAt = -1L
        MarkMeasuring(measuringScope(), MarkSelectors()).start(marks, controller, shown = { "ch1.xhtml" }, afterShown = { shownDrawnAt = currentTime }) {}

        advanceTimeBy(100)

        assertEquals(0L, shownDrawnAt)
    }

    @Test
    fun `a refresh while another is measuring does not measure at the same time`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = emptyMap()).also { it.shownDelayMs = 100 }
        val measuring = MarkMeasuring(measuringScope(), MarkSelectors())
        measuring.start(marks, controller, shown = { "ch1.xhtml" }) {}
        advanceTimeBy(50)

        measuring.start(marks, controller, shown = { "ch1.xhtml" }) {}
        advanceUntilIdle()

        assertEquals(1, controller.maxRunning)
    }

    @Test
    fun `a neighbour that had not loaded is not asked again by the next refresh of the same chapter`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap())
        val measuring = MarkMeasuring(measuringScope(), MarkSelectors())
        measuring.start(marks, controller, shown = { "ch1.xhtml" }) {}
        advanceUntilIdle()
        val firstRefresh = controller.neighbourAsks.size
        assertEquals(1 + MarkMeasuring.RETRY_DELAYS_MS.size, firstRefresh)

        measuring.start(marks, controller, shown = { "ch1.xhtml" }) {}
        advanceUntilIdle()
        assertEquals(firstRefresh, controller.neighbourAsks.size)

        measuring.start(marks, controller, shown = { "ch3.xhtml" }) {}
        advanceUntilIdle()
        assertTrue(controller.neighbourAsks.size > firstRefresh)
    }

    @Test
    fun `a shown chapter that never answers does not keep the marks from being drawn`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap()).also { it.hangShown = true }
        var shownDrawnAt = -1L
        MarkMeasuring(measuringScope(), MarkSelectors()).start(marks, controller, shown = { "ch1.xhtml" }, afterShown = { shownDrawnAt = currentTime }) {}

        advanceTimeBy(MarkSelectors.NEIGHBOUR_TIMEOUT_MS + 100)

        assertEquals(MarkSelectors.NEIGHBOUR_TIMEOUT_MS, shownDrawnAt)
    }

    @Test
    fun `a neighbour that loads after the retries is measured by a later refresh`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap())
        val selectors = MarkSelectors(now = { testScheduler.currentTime })
        val measuring = MarkMeasuring(measuringScope(), selectors)
        var applied = 0
        measuring.start(marks, controller, shown = { "ch1.xhtml" }) { applied++ }
        advanceUntilIdle()
        assertEquals(0, applied)
        controller.loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)"))
        advanceTimeBy(MarkSelectors.LATE_RETRY_MS + 100)

        measuring.start(marks, controller, shown = { "ch1.xhtml" }) { applied++ }
        advanceUntilIdle()

        assertEquals(1, applied)
        assertEquals("body > p:nth-child(150)", selectors.apply(marks).last().cssSelector)
    }

    @Test
    fun `marks of a search do not matter once the reader is closing`() {
        assertTrue(searchMeasuringCurrent(selectedIndex = 0, sessionId = 3, openSessionId = 3, closed = false))
        assertFalse(searchMeasuringCurrent(selectedIndex = 0, sessionId = 3, openSessionId = 3, closed = true))
    }
}
