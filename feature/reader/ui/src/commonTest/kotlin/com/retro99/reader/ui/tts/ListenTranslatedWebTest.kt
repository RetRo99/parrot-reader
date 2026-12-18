package com.retro99.reader.ui.tts

import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.TranslationResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The pure parts of the web's Listen translated (QA-BUG-0568): which sentences to translate, and what is spoken for a result. */
class ListenTranslatedWebTest {
    @Test fun `the sentence starting and two after it are wanted`() =
        assertEquals(listOf(4, 5, 6), listenWanted(at = 4, lastIndex = 20, asked = emptySet()))

    @Test fun `sentences already asked for are not asked again`() =
        assertEquals(listOf(6), listenWanted(at = 4, lastIndex = 20, asked = setOf(4, 5)))

    @Test fun `nothing past the last sentence is wanted`() =
        assertEquals(listOf(9), listenWanted(at = 9, lastIndex = 9, asked = emptySet()))

    @Test fun `a sentence before the start is not wanted`() =
        assertEquals(emptyList(), listenWanted(at = -1, lastIndex = 9, asked = emptySet()))

    @Test fun `a translation is what is spoken`() =
        assertEquals("Eins.", listenSpoken(TranslationResult.Text("Eins.")))

    @Test fun `an empty translation or a failure means the sentence is read as it is`() {
        assertNull(listenSpoken(TranslationResult.Text("  ")))
        assertNull(listenSpoken(TranslationResult.Failure(TranslationFailure.Failed)))
        assertNull(listenSpoken(TranslationResult.Failure(TranslationFailure.ModelMissing)))
    }

    @Test fun `only a missing model is told to the listener`() {
        assertEquals(BilingualHint.NoModel, listenHint(TranslationResult.Failure(TranslationFailure.ModelMissing)))
        assertNull(listenHint(TranslationResult.Failure(TranslationFailure.Failed)))
        assertNull(listenHint(TranslationResult.Text("Eins.")))
    }

    @Test fun `the engine hears a translation at once and a missing one only for the sentence being read`() {
        assertEquals(true, listenTell("Eins.", sentence = 6, current = 4))
        assertEquals(true, listenTell(null, sentence = 4, current = 4))
        assertEquals(false, listenTell(null, sentence = 6, current = 4))
    }
}
