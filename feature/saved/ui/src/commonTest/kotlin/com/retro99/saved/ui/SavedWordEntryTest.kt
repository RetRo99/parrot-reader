package com.retro99.saved.ui

import com.retro99.dictionary.DictionaryEntry
import com.retro99.dictionary.DictionaryGroup
import com.retro99.dictionary.DictionarySense
import com.retro99.saved.domain.model.SavedWord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SavedWordEntryTest {
    private val saved = SavedWord("Prešerna", "France Prešeren", "sl", "slovenski pesnik", "person")

    @Test fun `global Saved looks up the headword in the saved sense language`() = runTest {
        val refreshed = DictionaryEntry(saved.headword, groups = listOf(
            DictionaryGroup("person", listOf(DictionarySense("slovenski pesnik in pravnik", language = "sl"))),
        ))
        val entry = saved.lookupEntry { headword, language ->
            assertEquals("France Prešeren", headword)
            assertEquals("sl", language)
            refreshed
        }
        assertEquals(refreshed, entry)
    }

    @Test fun `an unavailable entry keeps the saved sense and its language`() = runTest {
        val entry = saved.lookupEntry { _, _ -> null }
        assertEquals(saved.headword, entry.headword)
        assertEquals(saved.partOfSpeech, entry.partOfSpeech)
        assertEquals(DictionarySense(saved.gloss, language = "sl"), entry.firstSense)
    }

    @Test fun `reader Saved uses the open book language when available`() = runTest {
        val entry = saved.copy(language = "en").lookupEntry("sl-SI") { _, language ->
            assertEquals("sl-SI", language)
            null
        }
        assertEquals("en", entry.firstSense.language)
    }

    @Test fun `a blank book language uses the saved sense language`() = runTest {
        saved.lookupEntry(" ") { _, language ->
            assertEquals("sl", language)
            null
        }
    }
}
