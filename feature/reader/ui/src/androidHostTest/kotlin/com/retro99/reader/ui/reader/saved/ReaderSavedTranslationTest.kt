package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.LanguageMode
import com.retro99.base.ui.translate.NoSentenceTranslator
import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.translate.TranslationResult
import com.retro99.dictionary.DefinitionState
import com.retro99.dictionary.DictionaryEntry
import com.retro99.dictionary.DictionaryGroup
import com.retro99.dictionary.DictionarySense
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.usecase.SaveSavedItemsUseCase
import com.retro99.saved.domain.usecase.DeleteSavedItemUseCase
import com.retro99.saved.domain.usecase.RestoreSavedItemUseCase
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.saved.ui.selection.SelectionMenuPreview
import com.retro99.saved.ui.selection.SelectionMenuSettings
import com.retro99.saved.ui.selection.SelectionShortcut
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.dictionary.DictionaryPackState
import com.retro99.dictionary.DictionaryService
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.usecase.ResolveSavedBookUseCase
import com.retro99.reader.domain.usecase.SavedBookIdentity
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageRect
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.navigator.TtsController
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.saved.domain.PendingSavedJump
import com.retro99.saved.ui.dictionary.LanguageModeSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSavedTranslationTest {
    @Test
    fun dismissingTheSelectionWhileTheBookTargetLoadsKeepsTheSheetClosed() = runTest {
        val reader = Reader(this)
        reader.items.handle(SavedAction.TranslateSentence)
        runCurrent()
        assertTrue(reader.resolvingBook.isCompleted)
        reader.items.handle(SavedAction.DismissSelection)
        reader.finishResolvingBook()
        runCurrent()

        assertNull(reader.state.selection)
        assertNull(reader.state.sentence)
    }

    @Test
    fun replacingTheSelectionWhileTheBookTargetLoadsKeepsTheSheetClosed() = runTest {
        val reader = Reader(this)
        reader.items.handle(SavedAction.TranslateSentence)
        runCurrent()
        assertTrue(reader.resolvingBook.isCompleted)
        reader.state = reader.state.copy(selection = selection("A different sentence."))
        reader.finishResolvingBook()
        runCurrent()

        assertNull(reader.state.sentence)
    }

    @Test
    fun movingTheSelectionHandlesWithoutChangingTheTextStillOpensTheSheet() = runTest {
        val reader = Reader(this)
        reader.items.handle(SavedAction.TranslateSentence)
        runCurrent()
        assertTrue(reader.resolvingBook.isCompleted)
        val selected = requireNotNull(reader.state.selection)
        reader.state = reader.state.copy(
            selection = selected.copy(text = selected.text.copy(rect = PageRect(3.0, 3.0, 10.0, 10.0))),
        )
        reader.finishResolvingBook()
        runCurrent()

        assertEquals("The selected sentence.", reader.state.sentence?.original)
        assertEquals("fr", reader.state.sentence?.to)
    }

    @Test
    fun anOpenReaderFollowsLanguageChangesWhenCopiesLinkAndUnlink() = runTest {
        val reader = Reader(backgroundScope)
        reader.state = reader.state.copy(selection = null)
        reader.finishResolvingBook(linked = false)
        reader.items.start("server", "book")
        runCurrent()
        assertEquals("en", reader.state.languageTarget)

        reader.copies.value = listOf(linkedCopy())
        runCurrent()
        assertEquals("fr", reader.state.languageTarget)
        assertEquals(LanguageMode.Sheet, reader.state.languageMode)

        reader.copies.value = emptyList()
        runCurrent()
        assertEquals("en", reader.state.languageTarget)
        assertEquals(LanguageMode.Off, reader.state.languageMode)

        reader.items.handle(SavedAction.SetLanguageTarget("de"))
        runCurrent()
        assertEquals("de", reader.state.languageTarget)
        assertEquals("fr", reader.linkedTarget())
    }

    @Test
    fun readAloudUsesTheLinkedTargetLanguageForThePairAndVoice() = runTest {
        val translator = mockk<SentenceTranslator>(relaxed = true) {
            every { available } returns true
            coEvery { pairOffered("en", "fr") } returns true
        }
        val voice = mockk<TtsController>(relaxed = true) {
            every { bilingualHints } returns emptyFlow()
            every { wordState } returns emptyFlow()
            every { wordFailures } returns emptyFlow()
        }
        val reader = Reader(backgroundScope, translator, voice)
        reader.state = reader.state.copy(selection = null)
        reader.enableLinkedListen()
        reader.copies.value = listOf(linkedCopy())
        reader.finishResolvingBook()
        reader.items.start("server", "book")
        runCurrent()

        assertTrue(reader.state.listenOffered)
        coVerify { translator.pairOffered("en", "fr") }
        verify { voice.setBilingual(translator, "en", "fr", true) }
    }

    @Test
    fun changingTheOpeningWhileEditingAppliesItToTheRetainedSelection() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.LookUp)
        runCurrent()
        select(reader, PageText("word", before = "First "))
        assertEquals(SelectionOpening.LookUp, reader.state.automaticOpening)
        reader.items.handle(SavedAction.ShowSelectionMenu)
        select(reader, reader.native!!.copy(rect = PageRect(12.0, 3.0, 25.0, 12.0)))
        assertNull(reader.state.automaticOpening)

        reader.items.handle(SavedAction.SetSelectionMenuEditing(true))
        reader.configure(SelectionOpening.Note)
        reader.native = null
        reader.events.emit(false)
        runCurrent()
        assertNull(reader.state.selectionNoteDraft)
        reader.items.handle(SavedAction.SetSelectionMenuEditing(false, SelectionOpening.LookUp))
        advanceTimeBy(200)
        assertEquals("word", reader.state.selection?.text?.quote)
        assertEquals(SelectionOpening.Note, reader.state.automaticOpening)
        assertEquals("First ", reader.state.selectionNoteDraft?.selection?.text?.before)
        assertEquals(0, reader.writes)

        reader.items.handle(SavedAction.CloseNoteEditor)
        assertNull(reader.state.selection)
        select(reader, PageText("word", before = "Second "))
        assertEquals(SelectionOpening.Note, reader.state.automaticOpening)
        assertEquals("Second ", reader.state.selectionNoteDraft?.selection?.text?.before)
    }

    @Test
    fun returningWithTheSameOpeningKeepsAnExplicitShowMenu() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.LookUp)
        runCurrent()
        select(reader, PageText("word"))
        reader.items.handle(SavedAction.ShowSelectionMenu)

        reader.items.handle(SavedAction.SetSelectionMenuEditing(true))
        reader.configure(SelectionOpening.LookUp, shortcuts = listOf(SelectionShortcut.Share))
        reader.items.handle(SavedAction.SetSelectionMenuEditing(false, SelectionOpening.LookUp))
        runCurrent()

        assertEquals("word", reader.state.selection?.text?.quote)
        assertNull(reader.state.automaticOpening)
        assertEquals(listOf(SelectionShortcut.Share), reader.state.menuConfig.shortcuts)
    }

    @Test
    fun relayoutKeepsTheSelectionWhileEditingUntilTheReaderChangesChapters() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu)
        runCurrent()
        select(reader, PageText("word"))
        reader.items.handle(SavedAction.SetSelectionMenuEditing(true))

        reader.moveTo("chapter.xhtml", progression = 0.1)
        assertEquals("word", reader.state.selection?.text?.quote)

        reader.moveTo("next.xhtml", progression = 0.0)
        assertNull(reader.state.selection)
    }

    // QA-BUG-3140: the web reader area flips by a pixel while a selection shows and re-reports the same page each time.
    @Test
    fun theSamePageReportedAgainKeepsTheSelectionAndANewPageDropsIt() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu)
        runCurrent()
        reader.moveTo("chapter.xhtml", progression = 0.2708, number = 19)
        select(reader, PageText("word"))

        reader.moveTo("chapter.xhtml", progression = 0.2653, number = 19)
        assertEquals("word", reader.state.selection?.text?.quote)

        reader.moveTo("chapter.xhtml", progression = 0.2653, number = 20)
        assertNull(reader.state.selection)
    }

    @Test
    fun returningAppliesTheNewPreviewAndShortcutOrderToTheCurrentMenu() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu)
        runCurrent()
        select(reader, PageText("word"))

        reader.items.handle(SavedAction.SetSelectionMenuEditing(true))
        val shortcuts = listOf(SelectionShortcut.Share, SelectionShortcut.LookUp)
        reader.configure(SelectionOpening.Menu, SelectionMenuPreview.Definition, shortcuts)
        reader.items.handle(SavedAction.SetSelectionMenuEditing(false, SelectionOpening.Menu))
        runCurrent()

        assertEquals("word", reader.state.selection?.text?.quote)
        assertNull(reader.state.automaticOpening)
        assertEquals(shortcuts, reader.state.menuConfig.shortcuts)
        assertEquals(SelectionMenuPreview.Definition, reader.state.menuConfig.activePreview)
        assertEquals("word", (reader.state.definition as? DefinitionState.Found)?.entry?.headword)
    }

    @Test
    fun returningWithSaveWordConfiguredKeepsTheMenuForAPhrase() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu)
        runCurrent()
        select(reader, PageText("a quiet morning"))

        reader.items.handle(SavedAction.SetSelectionMenuEditing(true))
        reader.configure(SelectionOpening.SaveWord)
        reader.items.handle(SavedAction.SetSelectionMenuEditing(false, SelectionOpening.Menu))
        runCurrent()

        assertEquals("a quiet morning", reader.state.selection?.text?.quote)
        assertNull(reader.state.automaticOpening)
        assertEquals(0, reader.writes)
    }

    @Test
    fun anUnsupportedAutomaticTranslationKeepsTheSelectionInTheMenu() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Translate, SelectionMenuPreview.Translation)
        runCurrent()
        select(reader, PageText("a quiet morning"))

        assertEquals("a quiet morning", reader.state.selection?.text?.quote)
        assertNull(reader.state.automaticOpening)
        assertFalse(reader.state.selectionTranslationExpanded)
        assertNull(reader.state.sentence)
        assertEquals(SelectionOpening.Translate, reader.state.menuConfig.opening)
        assertEquals(SelectionMenuPreview.Translation, reader.state.menuConfig.preview)
    }

    @Test
    fun anUnsupportedInlinePreviewKeepsTheSavedChoiceWithoutStartingTranslation() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu, SelectionMenuPreview.Translation)
        runCurrent()
        select(reader, PageText("a quiet morning"))

        assertNull(reader.state.automaticOpening)
        assertNull(reader.state.previewTranslation)
        assertEquals(SelectionMenuPreview.Translation, reader.state.menuConfig.preview)
    }

    @Test
    fun listenAfterCustomizeUsesTheRetainedSelectionWithoutNativeHandles() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu)
        reader.resolveListenFromRetainedSelection()
        runCurrent()
        select(reader, PageText("word", before = "First "))

        reader.items.handle(SavedAction.SetSelectionMenuEditing(true))
        reader.native = null
        reader.events.emit(false)
        runCurrent()
        reader.items.handle(SavedAction.SetSelectionMenuEditing(false, SelectionOpening.Menu))
        runCurrent()
        reader.items.handle(SavedAction.ReadFromHere)
        runCurrent()

        assertEquals(listOf("second-sentence" to "chapter.xhtml"), reader.listenRequests)
        assertNull(reader.state.selection)
    }

    @Test
    fun extendingTheSelectionBeforeItSettlesFallsBackToTheMenuAndNeverSavesAWord() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.SaveWord)
        runCurrent()
        reader.native = PageText("word", adjusting = true)
        reader.events.emit(true)
        runCurrent()
        advanceTimeBy(500)
        assertNull(reader.state.selection)
        select(reader, PageText("word and phrase"))
        assertNull(reader.state.automaticOpening)
        assertTrue(reader.stored.value.isEmpty())
        assertNull(reader.state.bar)
    }

    @Test
    fun dismissingTheSaveWordPromptOrChoosingShowMenuDoesNotSaveTheWord() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.SaveWord)
        runCurrent()
        select(reader, PageText("word"))
        assertEquals(SelectionOpening.SaveWord, reader.state.automaticOpening)
        assertTrue(reader.stored.value.isEmpty())

        reader.native = null // A modal can detach the native handles before the decision.
        reader.events.emit(false)
        runCurrent()
        assertEquals("word", reader.state.selection?.text?.quote)
        reader.items.handle(SavedAction.CloseSelectionWord)
        assertNull(reader.state.selection)
        assertNull(reader.state.automaticOpening)
        assertNull(reader.state.bar)

        select(reader, PageText("word", before = "another "))
        reader.items.handle(SavedAction.ShowSelectionMenu)
        assertEquals("word", reader.state.selection?.text?.quote)
        assertNull(reader.state.automaticOpening)
        assertTrue(reader.stored.value.isEmpty())
    }

    @Test
    fun confirmingSaveUsesTheRealGlossDuplicateSignalsDoNotRewriteAndUndoRestoresTheCollection() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.SaveWord)
        runCurrent()
        select(reader, PageText("word"))
        assertTrue(reader.stored.value.isEmpty())
        reader.items.handle(SavedAction.SaveSelectionWord)
        runCurrent()
        val word = requireNotNull(reader.stored.value.single().word)
        assertEquals("an actual definition", word.gloss)
        val confirmation = reader.state.bar as SavedBar.WordSaved
        assertNull(reader.state.selection)
        assertNull(reader.native)
        reader.events.emit(true)
        runCurrent()
        advanceTimeBy(180)
        runCurrent()
        assertEquals(confirmation, reader.state.bar)
        assertNull(reader.state.selection)
        assertEquals(1, reader.writes)
        reader.items.handle(SavedAction.BarUndo)
        runCurrent()
        assertTrue(reader.stored.value.isEmpty())
        assertNull(reader.state.automaticOpening)
        select(reader, PageText("missing", before = "other "))
        assertEquals(SelectionOpening.SaveWord, reader.state.automaticOpening)
        assertTrue(reader.state.definition is com.retro99.dictionary.DefinitionState.NotFound)
        assertTrue(reader.stored.value.isEmpty())
    }

    @Test
    fun selectingAPreviouslySavedWordKeepsItsOriginalAnchor() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.SaveWord)
        runCurrent()
        select(reader, PageText("word", before = "first "))
        reader.items.handle(SavedAction.SaveSelectionWord)
        runCurrent()
        val original = reader.stored.value.single()
        reader.items.handle(SavedAction.BarDismiss)
        select(reader, PageText("word", before = "second "))
        assertEquals(SelectionOpening.SaveWord, reader.state.automaticOpening)
        assertEquals("second ", reader.state.selection?.text?.before)
        assertNull(reader.state.bar)
        assertEquals(original, reader.stored.value.single())
        assertEquals(1, reader.writes)
    }

    @Test
    fun closingAnAutomaticDictionaryOrTranslationReturnsToTheBook() = runTest {
        val translator = mockk<SentenceTranslator>(relaxed = true) { every { available } returns true }
        val reader = Reader(backgroundScope, translator)
        reader.startMenu(SelectionOpening.LookUp)
        runCurrent()
        select(reader, PageText("word"))
        reader.items.handle(SavedAction.LookUpSelection)
        assertEquals("word", reader.state.dictionaryEntry?.headword)
        reader.items.handle(SavedAction.CloseDictionary)
        assertNull(reader.state.dictionaryEntry)
        assertNull(reader.state.selection)

        reader.configure(SelectionOpening.Translate, SelectionMenuPreview.Translation)
        runCurrent()
        select(reader, PageText("a phrase"))
        assertTrue(reader.state.selectionTranslationExpanded)
        reader.items.handle(SavedAction.SentenceClose)
        assertNull(reader.state.sentence)
        assertNull(reader.state.selection)

        select(reader, PageText("another phrase"))
        reader.items.handle(SavedAction.ShowSelectionMenu)
        assertEquals("another phrase", reader.state.selection?.text?.quote)
        assertNull(reader.state.automaticOpening)
        assertNull(reader.state.previewTranslation)
    }

    @Test
    fun anAutomaticDefinitionStaysLocalWithAnOutsideDictionaryUntilLookUpIsTapped() = runTest {
        val reader = Reader(backgroundScope)
        every { reader.handoff.showsBuiltInDefinition } returns false
        every { reader.handoff.lookUp("word", "en") } returns HandoffOutcome(HandoffKind.NoApp)
        reader.startMenu(SelectionOpening.LookUp)
        runCurrent()
        select(reader, PageText("word"))
        assertTrue(reader.state.definition is com.retro99.dictionary.DefinitionState.Found)
        verify(exactly = 0) { reader.handoff.lookUp(any(), any()) }
        reader.items.handle(SavedAction.ShowSelectionMenu)
        reader.items.handle(SavedAction.LookUpSelection)
        verify(exactly = 1) { reader.handoff.lookUp("word", "en") }
    }

    @Test
    fun translationPreviewUsesOnlySelectedTextAndNeverHandsItToAnExternalApp() = runTest {
        val translator = mockk<SentenceTranslator>(relaxed = true) {
            every { available } returns true
            every { supports(any()) } returns true
            coEvery { pairOffered("en", "fr") } returns true
            coEvery { missingModels("en", "fr") } returns emptyList()
            coEvery { translate(any(), "en", "fr") } returns TranslationResult.Text("le mot")
        }
        val reader = Reader(backgroundScope, translator)
        reader.startMenu(SelectionOpening.Menu, SelectionMenuPreview.Translation)
        runCurrent()
        select(reader, PageText("the word", before = "He knew ", after = " all along."))
        assertEquals("the word", reader.state.previewTranslation?.original)
        assertEquals("le mot", (reader.state.previewTranslation?.phase as SentencePhase.Ready).translation)
        reader.items.handle(SavedAction.PreviewTranslationDetails)
        assertEquals(reader.state.previewTranslation, reader.state.sentence)
        reader.items.handle(SavedAction.SentenceClose)
        coVerify(exactly = 1) { translator.translate("the word", "en", "fr") }
        verify(exactly = 0) { reader.handoff.translate(any()) }
        assertNull(reader.state.sentence)
        assertEquals("the word", reader.state.selection?.text?.quote)
    }

    @Test
    fun unsavedNotesFollowTheExactRangeAndWriteOnlyOnExplicitSave() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Note)
        runCurrent()
        val first = PageText("word", before = "first ")
        select(reader, first)
        reader.items.handle(SavedAction.ChangeSelectionNote("draft"))
        reader.items.handle(SavedAction.ShowSelectionMenu)
        assertTrue(reader.stored.value.isEmpty())
        select(reader, first.copy(before = "second "))
        assertEquals("", reader.state.selectionNoteDraft?.text)
        reader.items.handle(SavedAction.CloseNoteEditor)
        assertNull(reader.state.selection)
        select(reader, first)
        val restored = requireNotNull(reader.state.selectionNoteDraft)
        assertEquals("draft", restored.text)
        reader.items.handle(SavedAction.SaveNote(restored.item.id, restored.text))
        runCurrent()
        assertEquals("draft", reader.stored.value.single().note)
        assertNull(reader.state.selectionNoteDraft)
        assertNull(reader.state.selection)
    }

    @Test
    fun savingANoteOpenedFromTheSelectionMenuLeavesNoSelectionAndNoMenu() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Menu)
        runCurrent()
        select(reader, PageText("word", before = "first "))
        reader.items.handle(SavedAction.NoteSelection)
        runCurrent()
        val draft = requireNotNull(reader.state.selectionNoteDraft)
        reader.items.handle(SavedAction.SaveNote(draft.item.id, "kept"))
        runCurrent()
        assertEquals("kept", reader.stored.value.single().note)
        assertNull(reader.state.selectionNoteDraft)
        assertNull(reader.state.selection) // QA-BUG-3214: the selection menu came back over the still-selected text
    }

    @Test
    fun clearingAnExistingSelectionNoteKeepsTheHighlightAndEmptyNewNotesWriteNothing() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Note)
        runCurrent()
        val first = PageText("word", before = "first ")
        select(reader, first)
        val new = requireNotNull(reader.state.selectionNoteDraft)
        reader.items.handle(SavedAction.SaveNote(new.item.id, "   "))
        runCurrent()
        assertTrue(reader.stored.value.isEmpty())
        reader.items.handle(SavedAction.SaveNote(new.item.id, "keep the highlight"))
        runCurrent()
        val highlighted = reader.stored.value.single()
        select(reader, first.copy(before = "second "))
        select(reader, first)
        val existing = requireNotNull(reader.state.selectionNoteDraft)
        assertEquals(highlighted.id, existing.item.id)
        reader.items.handle(SavedAction.ChangeSelectionNote(""))
        reader.items.handle(SavedAction.SaveNote(existing.item.id, "   "))
        runCurrent()
        val cleared = reader.stored.value.single()
        assertNull(cleared.note)
        assertEquals(highlighted.id, cleared.id)
        assertEquals(highlighted.anchor, cleared.anchor)
        assertNull(reader.state.selectionNoteDraft)
    }

    @Test
    fun requestedLocalDefinitionsHaveTerminalResultsWhenTheLanguageOrPackIsUnavailable() = runTest {
        val reader = Reader(backgroundScope)
        reader.language = "fr"
        reader.pack.value = DictionaryPackState(installed = false)
        reader.startMenu(SelectionOpening.LookUp)
        runCurrent()
        select(reader, PageText("inconnu"))
        assertEquals(com.retro99.dictionary.DefinitionState.EnglishOnly, reader.state.definition)

        reader.items.handle(SavedAction.ShowSelectionMenu)
        reader.configure(SelectionOpening.Menu, SelectionMenuPreview.Definition)
        reader.language = null
        reader.pack.value = DictionaryPackState(installed = true)
        select(reader, PageText("unknown"))
        assertEquals(com.retro99.dictionary.DefinitionState.NotFound("unknown"), reader.state.definition)
        reader.configure(SelectionOpening.Menu)
        select(reader, PageText("absent"))
        assertNull(reader.state.definition)
    }

    @Test
    fun detachingTheNativeRangeStopsIdleReadsAndTheNextGestureRestartsPolling() = runTest {
        val reader = Reader(backgroundScope)
        reader.startMenu(SelectionOpening.Note)
        runCurrent()
        select(reader, PageText("word"))
        reader.native = null // iPhone can lose handles when the note takes focus without a dismissal signal.
        advanceTimeBy(100)
        runCurrent()
        val readsAtDetach = reader.nativeReads
        advanceTimeBy(800)
        runCurrent()
        assertEquals(readsAtDetach, reader.nativeReads)
        assertEquals("word", reader.state.selection?.text?.quote)

        reader.items.handle(SavedAction.ShowSelectionMenu)
        reader.configure(SelectionOpening.Menu)
        select(reader, PageText("new"))
        reader.native = PageText("new phrase") // Moving a handle can be reported only by the poll.
        advanceTimeBy(300)
        runCurrent()
        assertEquals("new phrase", reader.state.selection?.text?.quote)
        reader.native = null
        advanceTimeBy(100)
        runCurrent()
        assertNull(reader.state.selection)
    }

    private fun xrayVoice() = mockk<TtsController>(relaxed = true) {
        every { bilingualHints } returns emptyFlow()
        every { wordState } returns emptyFlow()
        every { wordFailures } returns emptyFlow()
    }

    private suspend fun TestScope.xrayLookups(shown: Boolean): Int {
        val reader = Reader(backgroundScope, voice = xrayVoice())
        var asked = 0
        coEvery { reader.xray.card(any(), any(), any(), any(), any(), any(), any()) } answers { asked++; null }
        reader.startMenu(SelectionOpening.Menu)
        reader.configureXRay(shown)
        runCurrent()
        select(reader, PageText("Alice"))
        return asked
    }

    @Test
    fun theXRayLookupRunsWhenTheMenuShowsIt() = runTest { assertEquals(1, xrayLookups(shown = true)) }

    @Test
    fun theXRayLookupIsSkippedWhenTheMenuHidesIt() = runTest { assertEquals(0, xrayLookups(shown = false)) }

    @Test
    fun theXRayFirstAppearanceJumpGoesThroughTheSharedReaderJump() = runTest {
        val reader = Reader(backgroundScope, voice = xrayVoice())
        val first = com.retro99.reader.domain.xray.XRayPlace("chapter-1.xhtml", 0.25, 10)
        coEvery { reader.xray.card(any(), any(), any(), any(), any(), any(), any()) } returns
            com.retro99.reader.domain.xray.XRayCard("Alice", 3, first, emptyList(), emptyList())
        reader.startMenu(SelectionOpening.Menu)
        runCurrent()
        select(reader, PageText("Alice"))

        reader.items.handle(SavedAction.XRayJumpToFirst)
        runCurrent()

        // navigate is the reader's goToSaved: it leaves the return point and the way-back pill (QA-BUG-3001).
        val jump = reader.jumps.single()
        assertEquals("chapter-1.xhtml", jump.href)
        assertEquals(0.25, jump.progression)
        assertNull(reader.state.selection)
    }

    private suspend fun TestScope.select(reader: Reader, text: PageText) {
        reader.native = text
        reader.events.emit(true)
        runCurrent()
        advanceTimeBy(180)
        runCurrent()
    }

    internal class Reader(
        scope: CoroutineScope,
        translator: SentenceTranslator = NoSentenceTranslator,
        voice: TtsController? = null,
    ) {
        var state = ReaderSavedState(selection = selection("The selected sentence."))
        val resolvingBook = CompletableDeferred<Unit>()
        private val bookIdentity = CompletableDeferred<SavedBookIdentity>()
        private val resolver = mockk<ResolveSavedBookUseCase>()

        init {
            coEvery { resolver(any(), any()) } coAnswers {
                resolvingBook.complete(Unit)
                bookIdentity.await()
            }
        }
        val copies = MutableStateFlow<List<LinkedCopy>>(emptyList())
        val events = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
        var native: PageText? = null
        var nativeReads = 0
        val listenRequests = mutableListOf<Pair<String, String>>()
        val jumps = mutableListOf<com.retro99.reader.ui.reader.ReaderSearchResult>()
        val xray = mockk<com.retro99.reader.domain.xray.BookXRay>()
        val stored = MutableStateFlow<List<SavedItem>>(emptyList())
        var writes = 0
        private val repository = mockk<SavedItemsRepository>(relaxed = true) {
            coEvery { save(any()) } coAnswers {
                val changes = firstArg<List<SavedItem>>()
                stored.value = (stored.value + changes).associateBy { it.id }.values.toList()
                writes++
            }
            coEvery { delete(any()) } coAnswers {
                val removed = stored.value.find { it.id == firstArg<String>() }
                stored.value = stored.value.filterNot { it == removed }
                removed
            }
        }
        val handoff = mockk<TextHandoffActions>(relaxed = true) {
            every { showsBuiltInDefinition } returns true
        }
        val controller = mockk<BookController>(relaxed = true) {
            every { selectionChanges } returns events
            coEvery { selectionForToolbar() } coAnswers { nativeReads++; native }
            every { clearSelection() } answers { native = null }
            every { savedDecorationTaps } returns emptyFlow()
            every { pageReloads } returns emptyFlow()
        }

        fun resolveListenFromRetainedSelection() {
            coEvery { controller.runPageScript(any()) } returns null
            coEvery { controller.runPageScript(match { "parrotSaved.selectionStartOffset(" in it }) } returns "57"
            coEvery { controller.getChapterSentences() } returns listOf(
                TtsSentence(index = 0, elementId = "first-sentence", text = "First sentence.", startOffset = 10),
                TtsSentence(index = 1, elementId = "second-sentence", text = "Second sentence.", startOffset = 40),
            )
        }
        var language: String? = "en"
        val pack = MutableStateFlow(DictionaryPackState(installed = true))
        private val dictionary = mockk<DictionaryService>(relaxed = true) {
            every { state } returns pack
            coEvery { lookup(any(), any()) } returns null
            coEvery { lookup("word", "en") } returns DictionaryEntry("word", groups = listOf(DictionaryGroup("noun", listOf(DictionarySense("an actual definition")))))
        }
        private val preferences = InMemoryPreferences().apply {
            putString(PreferencesKey.BookLanguageTarget("linked-copy"), "fr")
            putString(PreferencesKey.BookLanguageMode("linked-copy"), LanguageMode.Sheet.key)
        }
        private val languageSettings = LanguageModeSettings(preferences)
        private val menu = SelectionMenuSettings(preferences)
        var position: PositionUiModel? = null
        var isClosing = false

        fun configure(
            opening: SelectionOpening, preview: SelectionMenuPreview = SelectionMenuPreview.None,
            shortcuts: List<SelectionShortcut> = menu.current.shortcuts,
        ) = menu.save(menu.current, menu.current.copy(opening = opening, preview = preview, shortcuts = shortcuts))

        fun configureXRay(shown: Boolean) = menu.save(menu.current, menu.current.copy(xray = shown))

        fun startMenu(opening: SelectionOpening, preview: SelectionMenuPreview = SelectionMenuPreview.None) {
            state = state.copy(selection = null)
            position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, null, null, null, null, null)
            configure(opening, preview)
            copies.value = listOf(linkedCopy())
            finishResolvingBook()
            items.start("server", "book")
        }

        fun moveTo(href: String, progression: Double, number: Int? = null) {
            val newPosition = requireNotNull(position).copy(href = href, progression = progression, position = number)
            position = newPosition
            items.onPageChanged(newPosition)
        }

        fun linkedTarget(): String? = preferences.getStringOrNull(PreferencesKey.BookLanguageTarget("linked-copy"))

        fun enableLinkedListen() = languageSettings.setMode("linked-copy", LanguageMode.Listen)
        val items = ReaderSavedItems(
            scope = scope,
            bookController = { controller },
            state = { state },
            update = { state = it(state) },
            context = {
                ReaderSavedContext(
                    position = position,
                    bookTitle = "Test book",
                    bookAuthor = null,
                    isListening = false,
                    bookLanguage = language,
                    isClosing = isClosing,
                    chapterTitleFor = { _, _ -> null },
                )
            },
            listeningSentence = { null },
            navigate = { jumps += it },
            openSearch = {},
            observeBookItems = mockk { every { this@mockk(any(), any()) } returns stored },
            saveItems = SaveSavedItemsUseCase(repository),
            deleteItem = DeleteSavedItemUseCase(repository),
            restoreItem = RestoreSavedItemUseCase(repository),
            observeSyncState = mockk { every { this@mockk() } returns emptyFlow() },
            resolveBook = resolver,
            fileSharer = mockk(),
            pendingJump = PendingSavedJump(),
            onError = { error, _ -> throw error },
            dictionary = dictionary,
            xray = xray,
            bookFilePath = { "book.epub" },
            handoff = handoff,
            tts = { voice },
            translator = translator,
            readFrom = { id, href -> listenRequests += id to href },
            languageSettings = languageSettings,
            menuSettings = menu,
            observeLanguageCopies = { _, _ -> copies },
        )

        fun finishResolvingBook(linked: Boolean = true) {
            val uuids = if (linked) setOf("book", "linked-copy") else setOf("book")
            bookIdentity.complete(SavedBookIdentity("book", "book", setOf("book"), uuids))
        }
    }

    companion object {
        private fun linkedCopy() = mockk<LinkedCopy> {
            every { uuid } returns "linked-copy"
            every { key } returns CopyKey(CopySource.Library, "linked-copy")
        }

        private fun selection(sentence: String) = ReaderTextSelection("chapter.xhtml", null, PageText(sentence))
    }
}
