package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageMark
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** QA-BUG-0348 and QA-BUG-0347: the chapters kept ready beside the one shown are measured too, once they have loaded. */
class MarkSelectorsMeasureTest {
    private fun mark(id: String, href: String) = PageMark(id = id, href = href, quote = "twice", tappable = true, progression = 0.7)

    @Test
    fun `a chapter kept ready beside the shown one is measured in its own page`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)")))
        val selectors = MarkSelectors()
        val marks = listOf(mark("a", "ch1.xhtml"), mark("b", "ch2.xhtml"))

        assertTrue(selectors.measure(marks, controller) { "ch1.xhtml" })

        assertEquals(listOf("body > p:nth-child(3)", "body > p:nth-child(150)"), selectors.apply(marks).map { it.cssSelector })
        assertEquals(1, controller.shownCalls)
        assertEquals(listOf("ch2.xhtml"), controller.neighbourCalls)
    }

    @Test
    fun `a neighbour that has not loaded yet answers nothing and is measured when it has`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap())
        val selectors = MarkSelectors()
        val marks = listOf(mark("b", "ch2.xhtml"))

        assertFalse(selectors.measure(marks, controller) { "ch1.xhtml" })
        assertTrue(selectors.hasUnmeasuredNeighbour(marks, "ch1.xhtml"))

        controller.loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)"))
        assertTrue(selectors.measure(marks, controller, retryUnloaded = true) { "ch1.xhtml" })
        assertFalse(selectors.hasUnmeasuredNeighbour(marks, "ch1.xhtml"))
        assertEquals("body > p:nth-child(150)", selectors.apply(marks).single().cssSelector)
    }

    @Test
    fun `a neighbour with its paths is not asked again but the shown chapter is`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)")))
        val selectors = MarkSelectors()
        val marks = listOf(mark("a", "ch1.xhtml"), mark("b", "ch2.xhtml"))
        selectors.measure(marks, controller) { "ch1.xhtml" }

        assertFalse(selectors.measure(marks, controller) { "ch1.xhtml" })

        assertEquals(2, controller.shownCalls)
        assertEquals(listOf("ch2.xhtml"), controller.neighbourCalls)
    }

    @Test
    fun `a long list leaves the shown chapter alone once all its marks have a path`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = emptyMap())
        val selectors = MarkSelectors()
        val marks = listOf(mark("a", "ch1.xhtml"))
        selectors.measure(marks, controller, remeasureShown = false) { "ch1.xhtml" }
        selectors.measure(marks, controller, remeasureShown = false) { "ch1.xhtml" }

        assertEquals(1, controller.shownCalls)
    }

    @Test
    fun `the shown chapter's answer is dropped when the chapter turned while measuring`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = emptyMap())
        val selectors = MarkSelectors()
        val marks = listOf(mark("a", "ch1.xhtml"))
        var shownNow = "ch1.xhtml"
        controller.onShownAsked = { shownNow = "ch2.xhtml" }

        assertFalse(selectors.measure(marks, controller) { shownNow })

        assertNull(selectors.apply(marks).single().cssSelector)
    }

    @Test
    fun `a neighbour whose page never answers is given up on after a time limit`() = runTest(timeout = 5.seconds) {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = emptyMap()).also { it.hangNeighbours = setOf("ch2.xhtml") }
        val selectors = MarkSelectors()
        val marks = listOf(mark("a", "ch1.xhtml"), mark("b", "ch2.xhtml"))

        assertTrue(selectors.measure(marks, controller) { "ch1.xhtml" })

        assertEquals("body > p:nth-child(3)", selectors.apply(marks).first().cssSelector)
        assertEquals(MarkSelectors.NEIGHBOUR_TIMEOUT_MS, currentTime)
    }

    @Test
    fun `the shown chapter is measured before the neighbours whatever the order of the marks`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)")))
        val marks = listOf(mark("b", "ch2.xhtml"), mark("a", "ch1.xhtml"))

        MarkSelectors().measure(marks, controller) { "ch1.xhtml" }

        assertEquals(listOf("shown", "ch2.xhtml"), controller.order)
    }

    @Test
    fun `measuring only the neighbours leaves the shown chapter alone and the other way round`() = runTest {
        val controller = PagesFake(shown = mapOf("a" to "body > p:nth-child(3)"), loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)")))
        val marks = listOf(mark("a", "ch1.xhtml"), mark("b", "ch2.xhtml"))

        MarkSelectors().measure(marks, controller, chapters = MeasuredChapters.Shown) { "ch1.xhtml" }
        assertEquals(listOf("shown"), controller.order)

        controller.order.clear()
        MarkSelectors().measure(marks, controller, chapters = MeasuredChapters.Neighbours) { "ch1.xhtml" }
        assertEquals(listOf("ch2.xhtml"), controller.order)
    }

    @Test
    fun `a chapter that was asked and had not loaded is not asked again until the retries or another shown chapter`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap())
        val selectors = MarkSelectors()
        val marks = listOf(mark("b", "ch2.xhtml"))

        selectors.measure(marks, controller) { "ch1.xhtml" }
        selectors.measure(marks, controller) { "ch1.xhtml" }
        assertEquals(1, controller.neighbourAsks.size)

        selectors.measure(marks, controller, retryUnloaded = true) { "ch1.xhtml" }
        assertEquals(2, controller.neighbourAsks.size)

        selectors.measure(marks, controller) { "ch3.xhtml" }
        assertEquals(3, controller.neighbourAsks.size)
    }

    @Test
    fun `a chapter that has loaded since is measured by the retry and then remembered no more as unloaded`() = runTest {
        val controller = PagesFake(shown = emptyMap(), loaded = emptyMap())
        val selectors = MarkSelectors()
        val marks = listOf(mark("b", "ch2.xhtml"))
        selectors.measure(marks, controller) { "ch1.xhtml" }

        controller.loaded = mapOf("ch2.xhtml" to mapOf("b" to "body > p:nth-child(150)"))

        assertTrue(selectors.measure(marks, controller, retryUnloaded = true) { "ch1.xhtml" })
        assertEquals("body > p:nth-child(150)", selectors.apply(marks).single().cssSelector)
    }

    @Test
    fun `retries for one shown chapter run once`() {
        val selectors = MarkSelectors()
        val marks = listOf(mark("b", "ch2.xhtml"))

        assertTrue(selectors.needsRetry(marks, "ch1.xhtml"))
        selectors.retried("ch1.xhtml")
        assertFalse(selectors.needsRetry(marks, "ch1.xhtml"))
        assertTrue(selectors.needsRetry(marks, "ch3.xhtml"))
        selectors.forgetNotLoaded()
        assertTrue(selectors.needsRetry(marks, "ch1.xhtml"))
    }
}

/** A controller whose shown page and loaded neighbours answer [SavedPageScript.locate] with the given paths. */
internal class PagesFake(
    private val shown: Map<String, String>,
    var loaded: Map<String, Map<String, String>>,
) : BookController {
    var shownCalls = 0
    val neighbourCalls = mutableListOf<String>()
    /** Every neighbour ask, loaded or not. */
    val neighbourAsks = mutableListOf<String>()
    /** Every ask in order: "shown" or the neighbour's href. */
    val order = mutableListOf<String>()
    var hangNeighbours: Set<String> = emptySet()
    var hangShown = false
    var shownDelayMs = 0L
    var running = 0
    var maxRunning = 0
    var onShownAsked: () -> Unit = {}

    private fun json(answer: Map<String, String>) = answer.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value}\"" }

    override suspend fun runPageScript(script: String): String? {
        shownCalls++
        if (hangShown) awaitCancellation()
        order += "shown"
        onShownAsked()
        running++
        maxRunning = maxOf(maxRunning, running)
        try {
            if (shownDelayMs > 0) delay(shownDelayMs)
        } finally {
            running--
        }
        return json(shown)
    }

    override suspend fun runPageScriptIn(href: String, script: () -> String): String? {
        neighbourAsks += href
        order += href
        if (href in hangNeighbours) awaitCancellation()
        val answer = loaded[href] ?: return null
        script()
        neighbourCalls += href
        return json(answer)
    }

    override val hasMediaOverlays: Boolean = false
    override val currentLocator = emptyFlow<LocatorState>()
    override val sentenceDoubleTapEvents = MutableSharedFlow<SentenceDoubleTapEvent>()
    override fun goToNextPage() = Unit
    override fun goToPreviousPage() = Unit
    override fun goToChapter(href: String) = Unit
    override fun goToLocator(locator: LocatorState) = Unit
    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
    override suspend fun getChapterPageInfo() = null
    override suspend fun getVisibleSentenceId() = null
    override fun close() = Unit
}
