package com.retro99.reader.ui.reader.saved

import com.retro99.saved.ui.selection.SelectionShortcut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.retro99.dictionary.DefinitionState
import com.retro99.dictionary.DictionaryEntry
import com.retro99.dictionary.DictionaryGroup
import com.retro99.dictionary.DictionarySense

class SelectionToolbarActionsTest {
    private fun available(
        singleWord: Boolean = true, knownName: Boolean = false, listen: Boolean = true,
        translate: Boolean = true, sentence: Boolean = true, thisIs: Boolean = true, ask: Boolean = true,
        pronunciation: Boolean = true,
    ) = selectionAvailableShortcuts(singleWord, knownName, listen, translate, sentence, thisIs, ask, pronunciation)

    @Test
    fun ordinaryPhrasesFilterWordOnlyActions() {
        val actions = available(singleWord = false)
        assertFalse(SelectionShortcut.LookUp in actions)
        assertFalse(SelectionShortcut.SaveWord in actions)
        assertTrue(SelectionShortcut.Translate in actions)
        assertTrue(SelectionShortcut.Note in actions)
    }

    @Test
    fun recognizedMultiwordNameCanStillBeLookedUpManually() {
        val actions = available(singleWord = false, knownName = true)
        assertTrue(SelectionShortcut.LookUp in actions)
        assertFalse(SelectionShortcut.SaveWord in actions)
    }

    @Test
    fun bookCapabilitiesAlsoApplyToTheOverflow() {
        assertEquals(listOf(SelectionShortcut.Highlight, SelectionShortcut.Copy, SelectionShortcut.LookUp,
            SelectionShortcut.Note, SelectionShortcut.Search, SelectionShortcut.Share, SelectionShortcut.QuoteCard,
            SelectionShortcut.SaveWord), available(listen = false, translate = false, sentence = false, thisIs = false,
            ask = false, pronunciation = false))
    }

    @Test
    fun eachReaderCapabilityGatesItsOwnShortcut() {
        val all = SelectionShortcut.entries.toList()
        assertEquals(all, available())
        mapOf(
            SelectionShortcut.Listen to available(listen = false),
            SelectionShortcut.Translate to available(translate = false),
            SelectionShortcut.TranslateSentence to available(sentence = false),
            SelectionShortcut.ThisIs to available(thisIs = false),
            SelectionShortcut.Ask to available(ask = false),
            SelectionShortcut.FixPronunciation to available(pronunciation = false),
        ).forEach { (shortcut, listed) -> assertEquals(all - shortcut, listed, shortcut.name) }
    }

    private val entry = DictionaryEntry("word", null, listOf(DictionaryGroup("noun", listOf(DictionarySense("a unit of language")))))

    @Test
    fun lookUpAlwaysOpensParrotsSheetWhileTheBuiltInDictionaryIsOn() {
        assertEquals(LookUpTarget.Sheet, lookUpTarget(showsBuiltInDefinition = true))
    }

    // The only way out is the person's own choice of another dictionary app in settings.
    @Test
    fun lookUpGoesToTheChosenOutsideAppOnlyWhenTheBuiltInDictionaryIsOff() {
        assertEquals(LookUpTarget.OutsideApp, lookUpTarget(showsBuiltInDefinition = false))
    }

    @Test
    fun theSheetShowsLoadingWhileTheDefinitionIsStillComing() {
        assertEquals(LookUpBody.Loading, lookUpBody(loading = true, definition = null, word = "word"))
    }

    @Test
    fun theSheetShowsTheEntryOnceFound() {
        assertEquals(LookUpBody.Entry(entry), lookUpBody(loading = false, definition = DefinitionState.Found(entry), word = "word"))
    }

    @Test
    fun theSheetSaysWhatItCannotOpenAndKeepsTheOutsideAppOption() {
        assertEquals(LookUpBody.Message(DefinitionState.EnglishOnly), lookUpBody(false, DefinitionState.EnglishOnly, "word"))
        assertEquals(LookUpBody.Message(DefinitionState.NotFound("zzz")), lookUpBody(false, DefinitionState.NotFound("zzz"), "zzz"))
    }

    @Test
    fun noResultAtAllReadsAsNoDefinitionForTheWord() {
        assertEquals(LookUpBody.Message(DefinitionState.NotFound("a few words")), lookUpBody(false, null, "a few words"))
    }
}
