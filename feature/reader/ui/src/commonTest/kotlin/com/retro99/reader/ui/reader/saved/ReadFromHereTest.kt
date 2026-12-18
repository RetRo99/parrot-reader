package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageAnchor
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadFromHereTest {

    private val anchor = PageAnchor(quote = "little known")
    private val sentences = listOf(
        TtsSentence(index = 0, elementId = "parrot-sentence-0", text = "It is a truth.", startOffset = 10),
        TtsSentence(index = 1, elementId = "parrot-sentence-1", text = "However little known.", startOffset = 40),
        TtsSentence(index = 2, elementId = "parrot-sentence-2", text = "My dear Mr. Bennet.", startOffset = 90),
    )

    @Test
    fun `not offered when the platform cannot read from a selection`() {
        val readFromHere = ReadFromHere({ FakeBookController(canRead = false) }) { _, _ -> }
        assertFalse(readFromHere.offered)
    }

    @Test
    fun `offered when the platform can`() {
        val readFromHere = ReadFromHere({ FakeBookController(canRead = true) }) { _, _ -> }
        assertTrue(readFromHere.offered)
    }

    @Test
    fun `pressing it clears the selection and reads from the sentence holding the selection's start`() = runTest {
        val asked = mutableListOf<Pair<String, String>>()
        var cleared = false
        val readFromHere = ReadFromHere({ FakeBookController(offset = "57", sentences = sentences) }) { id, href ->
            assertTrue(cleared, "the selection goes before reading starts")
            asked += id to href
        }

        readFromHere.press("chapter-1.xhtml", anchor) { cleared = true }

        assertEquals(listOf("parrot-sentence-1" to "chapter-1.xhtml"), asked)
    }

    @Test
    fun `a selection before the first sentence reads from the first sentence`() = runTest {
        val asked = mutableListOf<String>()
        val readFromHere = ReadFromHere({ FakeBookController(offset = "3", sentences = sentences) }) { id, _ -> asked += id }

        readFromHere.press("chapter-1.xhtml", anchor) {}

        assertEquals(listOf("parrot-sentence-0"), asked)
    }

    @Test
    fun `an unresolved selection asks for nothing`() = runTest {
        val asked = mutableListOf<String>()
        var cleared = false
        val readFromHere = ReadFromHere({ FakeBookController(offset = null, sentences = sentences) }) { id, _ -> asked += id }

        readFromHere.press("chapter-1.xhtml", anchor) { cleared = true }

        assertTrue(asked.isEmpty())
        assertTrue(cleared)
    }
}

private class FakeBookController(
    private val canRead: Boolean = true,
    private val offset: String? = null,
    private val sentences: List<TtsSentence> = emptyList(),
) : BookController {
    override val canReadFromSelection: Boolean get() = canRead
    override suspend fun runPageScript(script: String): String? = offset
    override suspend fun getChapterSentences(): List<TtsSentence> = sentences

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
