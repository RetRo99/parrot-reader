package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.TocItemUiModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class TocAnchorStartsTest {
    private val toc = listOf(TocItemUiModel("c34.xhtml", "Chapter III"), TocItemUiModel("c34.xhtml#iv", "Chapter IV"))

    private fun page(pages: Int, progression: Double = 0.0) = LocatorState(
        href = "c34.xhtml", type = "application/xhtml+xml", title = null, progression = progression,
        position = null, totalProgression = null, fragments = null, chapterInfo = ChapterInfo(currentPage = 1, totalPages = pages),
    )

    @Test
    fun `RA-50 a reflow reads the anchor starts again`() = runTest {
        val locator = MutableStateFlow(page(10))
        val settings = MutableStateFlow<Any?>("font 100")
        val reads = mutableListOf<String>()
        tocAnchorStartsReads(locator, settings, MutableStateFlow(toc)) { href, _ -> reads += href; null }
            .launchIn(backgroundScope)
        runCurrent()
        locator.value = page(10, progression = 0.1) // a page turn is not a reflow
        runCurrent()
        assertEquals(1, reads.size)
        locator.value = page(12, progression = 0.1) // rotation or window size: the page count changes
        runCurrent()
        assertEquals(2, reads.size, "a new page count reads again")
        settings.value = "font 140" // font size, margins, spacing, paged or scroll
        runCurrent()
        assertEquals(3, reads.size, "new settings read again")
    }

    @Test
    fun `RA-50 a jump to another file shows the entry gone to until its starts are read`() {
        val c34 = FileAnchorStarts("c34.xhtml", mapOf("iv" to 0.25))
        assertEquals(FileAnchorStarts("c34.xhtml#iv", emptyMap()), anchorStartsForJump(null, "c5.xhtml", "c34.xhtml#iv"))
        assertEquals(c34, anchorStartsForJump(c34, "c34.xhtml", "c34.xhtml"), "starts read for the shown file stay")
        // A second jump in the same file before the starts came: the newer entry answers.
        assertEquals(
            FileAnchorStarts("c34.xhtml", emptyMap()),
            anchorStartsForJump(FileAnchorStarts("c34.xhtml#iv", emptyMap()), "c34.xhtml", "c34.xhtml"),
        )
    }

    @Test
    fun `RA-50 a late read of the file left does not replace the wait for the file gone to`() {
        val waiting = FileAnchorStarts("c34.xhtml#iv", emptyMap())
        assertEquals(waiting, keptAnchorStarts(waiting, "c5.xhtml", null))
        val read = FileAnchorStarts("c34.xhtml", mapOf("iv" to 0.25))
        assertEquals(read, keptAnchorStarts(waiting, "c34.xhtml", read))
        assertEquals(null, keptAnchorStarts(waiting, "c34.xhtml", null), "a failed read goes back to the spread rule")
    }
}
