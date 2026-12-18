package com.retro99.reader.ui.navigator

import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTocEntry
import com.retro99.reader.ui.bridge.FakeEpubReaderBridge
import com.retro99.reader.ui.bridge.PositionLocator
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.server.api.TextAnchor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The places the iPhone reader saves and syncs, pinned before the iPhone and web controllers were merged. */
@OptIn(ExperimentalCoroutinesApi::class)
class IosBookControllerLocatorTest {
    private val dispatcher = StandardTestDispatcher()
    private val bridge = FakeEpubReaderBridge()
    private var anchor: String? = """{"status":"success","before":"It is a","after":"truth universally acknowledged"}"""

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        bridge.scriptAnswer = { script ->
            when (script) {
                ChapterPageCalculator.getPageCalculationScript() -> """{"status":"success","currentPage":2,"totalPages":9}"""
                ChapterWordCountCalculator.getWordCountScript() -> """{"status":"success","wordCount":1200}"""
                ChapterSentenceExtractor.getTextAnchorScript() -> anchor
                else -> null
            }
        }
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun controller() = IosBookController(bridge, EpubPublication(bridge, "local", "book-1"), NoSpine)

    private val page = PositionLocator(
        href = "OEBPS/ch1.xhtml",
        type = "application/xhtml+xml",
        title = "Chapter 1",
        progression = 0.25,
        position = 3,
        totalProgression = 0.1,
    )

    private fun place(textAnchor: TextAnchor?) = LocatorState(
        href = "OEBPS/ch1.xhtml",
        type = "application/xhtml+xml",
        title = "Chapter 1",
        progression = 0.25,
        position = 3,
        totalProgression = 0.1,
        fragments = null,
        chapterInfo = ChapterInfo(currentPage = 2, totalPages = 8, totalWords = 1200),
        textAnchor = textAnchor,
    )

    @Test
    fun `a page with its words is saved once with them`() = runTest(dispatcher) {
        val controller = controller()
        val saved = mutableListOf<LocatorState>()
        backgroundScope.launch { controller.currentLocator.collect { saved += it } }
        runCurrent()
        bridge.onPosition!!(page)
        advanceTimeBy(5_000)
        assertEquals(listOf(place(TextAnchor.of("It is a", "truth universally acknowledged"))), saved)
        controller.close()
    }

    @Test
    fun `a page whose words are not ready is saved again with them a second later`() = runTest(dispatcher) {
        anchor = null
        val controller = controller()
        val saved = mutableListOf<LocatorState>()
        backgroundScope.launch { controller.currentLocator.collect { saved += it } }
        runCurrent()
        bridge.onPosition!!(page)
        runCurrent()
        anchor = """{"status":"success","before":"It is a","after":"truth universally acknowledged"}"""
        advanceTimeBy(5_000)
        assertEquals(listOf(place(null), place(TextAnchor.of("It is a", "truth universally acknowledged"))), saved)
        controller.close()
    }

    @Test
    fun `narration lights a sentence already on the page without going to its start`() = runTest(dispatcher) {
        val visible = SentenceVisibilityChecker.getVisibilityCheckScript("s3")
        val before = bridge.scriptAnswer
        bridge.scriptAnswer = { script ->
            if (script == visible) """{"status":"found","totalLines":2,"linesOffScreen":1,"firstCharOffset":-0.5,"vw":400}""" else before(script)
        }
        val controller = shownOnPage()
        controller.applyHighlightWithPageTurn(sentence("s3"), sentenceDurationMs = 2_000)
        controller.applyHighlightWithPageTurn(sentence("s9"), sentenceDurationMs = 2_000)
        assertEquals(listOf("mark", "apply"), bridge.highlights)
        controller.close()
    }

    @Test
    fun `narration in the next chapter moves there though the shown chapter has the same id`() = runTest(dispatcher) {
        val visible = SentenceVisibilityChecker.getVisibilityCheckScript("s3")
        val before = bridge.scriptAnswer
        bridge.scriptAnswer = { script ->
            if (script == visible) """{"status":"found","totalLines":1,"linesOffScreen":0,"firstCharOffset":0.1,"vw":400}""" else before(script)
        }
        val controller = shownOnPage()
        controller.applyHighlightWithPageTurn(sentence("s3", href = "OEBPS/ch2.xhtml"), sentenceDurationMs = 2_000)
        assertEquals(listOf("apply"), bridge.highlights)
        controller.close()
    }

    @Test
    fun `a facing page double tap uses its resource even with the same id on both pages`() = runTest(dispatcher) {
        val controller = shownOnPage()
        val taps = mutableListOf<SentenceDoubleTapEvent>()
        backgroundScope.launch { controller.sentenceDoubleTapEvents.collect { taps += it } }
        runCurrent()

        val facingHref = "OEBPS/ch2.xhtml"
        val reportTap = requireNotNull(bridge.onSentenceTap)
        reportTap("s3", page.href)
        reportTap("s3", facingHref)
        runCurrent()
        assertEquals(emptyList(), taps)

        reportTap("s3", facingHref)
        runCurrent()
        assertEquals(listOf(SentenceDoubleTapEvent("s3", facingHref)), taps)
        controller.close()
    }

    /** A controller whose page of chapter 1 is on screen. */
    private fun TestScope.shownOnPage() = controller().also {
        backgroundScope.launch { it.currentLocator.collect {} }
        runCurrent()
        bridge.onPosition!!(page)
        advanceTimeBy(5_000)
    }

    private fun sentence(id: String, href: String = page.href) = LocatorState(href, page.type, null, 0.3, null, null, listOf(id))

    private object NoSpine : EpubSpineReader {
        override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = error("unused")
        override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = error("unused")
        override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = error("unused")
        override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = error("unused")
    }
}
