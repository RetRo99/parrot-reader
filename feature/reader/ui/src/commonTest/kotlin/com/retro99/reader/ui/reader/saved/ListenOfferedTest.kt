package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.LanguageMode
import com.retro99.base.ui.translate.NoSentenceTranslator
import com.retro99.base.ui.translate.SentenceTranslator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/** QA-BUG-2126: the Listen translated switch and the saved Listen mode follow whether the pair is offered. */
class ListenOfferedTest {
    private val translator = NoSentenceTranslator

    @Test fun `an unknown book language does not offer Listen translated`() = runTest {
        assertEquals(false, listenPairOffered(null, "de", translator))
    }

    @Test fun `the same language needs no translation and is offered`() = runTest {
        assertEquals(true, listenPairOffered("de", "de", translator))
    }

    private fun pairsAnswering(offered: Boolean) = object : SentenceTranslator by NoSentenceTranslator {
        override suspend fun pairOffered(from: String, to: String) = offered
    }

    @Test fun `a different pair the translator does not offer is not offered`() = runTest {
        assertEquals(false, listenPairOffered("fr", "de", pairsAnswering(offered = false)))
    }

    @Test fun `a different pair the translator offers is offered`() = runTest {
        assertEquals(true, listenPairOffered("fr", "de", pairsAnswering(offered = true)))
    }

    @Test fun `the same language is offered even when the translator offers no pair`() = runTest {
        assertEquals(true, listenPairOffered("de", "de", pairsAnswering(offered = false)))
    }

    @Test fun `a saved Listen mode is not followed when the pair is not offered`() {
        assertEquals(LanguageMode.Off, followedMode(LanguageMode.Listen, listenOffered = false))
        assertEquals(LanguageMode.Listen, followedMode(LanguageMode.Listen, listenOffered = true))
        assertEquals(LanguageMode.Bilingual, followedMode(LanguageMode.Bilingual, listenOffered = false))
    }
}
