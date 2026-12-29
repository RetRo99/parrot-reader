package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import com.retro99.saved.ui.savedPagePercentages
import io.mockk.coEvery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSavedPageMeasurementTest {
    @Test
    fun activeReaderRecordsVerifiedPage() = runTest {
        val reader = ReaderSavedTranslationTest.Reader(backgroundScope)
        val word = word()
        reader.position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, 0.2, null, 0.2, null, null)
        reader.state = reader.state.copy(items = listOf(word))
        coEvery { reader.controller.awaitPageLayout() } returns Unit
        coEvery { reader.controller.runPageScript(any()) } returns "on"
        savedPagePercentages.readerOpened()
        reader.items.onLayoutChanged()
        advanceTimeBy(300)
        runCurrent()
        assertEquals(0.2, savedPagePercentages.get(word))
    }

    @Test
    fun oldReaderCannotStartPageRefreshAfterReopen() = runTest {
        val reader = ReaderSavedTranslationTest.Reader(backgroundScope)
        val word = word()
        reader.position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, 0.2, null, 0.2, null, null)
        reader.state = reader.state.copy(items = listOf(word))
        coEvery { reader.controller.awaitPageLayout() } returns Unit
        coEvery { reader.controller.runPageScript(any()) } returns "on"
        savedPagePercentages.readerOpened()
        reader.items.onLayoutChanged()

        reader.isClosing = true
        savedPagePercentages.readerClosed()
        savedPagePercentages.readerOpened()
        advanceTimeBy(300)
        runCurrent()
        assertNull(savedPagePercentages.get(word))
    }

    @Test
    fun oldReaderCannotRecordAfterLayoutWaitAndReopen() = runTest {
        val reader = ReaderSavedTranslationTest.Reader(backgroundScope)
        val word = word()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        reader.position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, 0.2, null, 0.2, null, null)
        reader.state = reader.state.copy(items = listOf(word))
        coEvery { reader.controller.awaitPageLayout() } coAnswers { started.complete(Unit); release.await() }
        coEvery { reader.controller.runPageScript(any()) } returns "on"
        savedPagePercentages.readerOpened()
        reader.items.onLayoutChanged()
        advanceTimeBy(300)
        runCurrent()
        assertTrue(started.isCompleted)

        reader.isClosing = true
        savedPagePercentages.readerClosed()
        savedPagePercentages.readerOpened()
        release.complete(Unit)
        runCurrent()
        assertNull(savedPagePercentages.get(word))
    }

    @Test
    fun oldReaderCannotRecordAfterPageScriptAndReopen() = runTest {
        val reader = ReaderSavedTranslationTest.Reader(backgroundScope)
        val word = word()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        reader.position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, 0.2, null, 0.2, null, null)
        reader.state = reader.state.copy(items = listOf(word))
        coEvery { reader.controller.awaitPageLayout() } returns Unit
        coEvery { reader.controller.runPageScript(any()) } coAnswers { started.complete(Unit); release.await(); "on" }
        savedPagePercentages.readerOpened()
        reader.items.onLayoutChanged()
        advanceTimeBy(300)
        runCurrent()
        assertTrue(started.isCompleted)

        reader.isClosing = true
        savedPagePercentages.readerClosed()
        savedPagePercentages.readerOpened()
        release.complete(Unit)
        runCurrent()
        assertNull(savedPagePercentages.get(word))
    }

    private fun word() = SavedItem(
        id = "word", book = SavedBookRef("library:book", "book", "Book", null), type = SavedItemType.Word,
        location = SavedLocation("chapter.xhtml", "application/xhtml+xml", 0.2, 0.2, null, "Chapter"),
        anchor = TextAnchor(null, "word", null), color = null, note = null, audio = null, snippetPending = false,
        createdAt = Instant.fromEpochMilliseconds(0), updatedAt = Instant.fromEpochMilliseconds(0), remoteRevision = null,
    )
}
