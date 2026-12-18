package com.retro99.base.ui.translate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SentenceTranslationTest {
    @Test fun `a word in the middle gives its whole sentence`() =
        assertEquals("The cat sat on the mat.", sentenceAround("He ran home. The ", "cat", " sat on the mat. Then he left."))

    @Test fun `a word at the start of a sentence`() =
        assertEquals("Cats purr.", sentenceAround("Dogs bark. ", "Cats", " purr. Birds sing."))

    @Test fun `a word at the end of a sentence keeps its full stop`() =
        assertEquals("It was a long day.", sentenceAround("Yes. It was a long ", "day", ". Night came."))

    @Test fun `no context gives the selection itself`() =
        assertEquals("hello", sentenceAround("", "hello", ""))

    @Test fun `a blank selection gives nothing`() =
        assertEquals("", sentenceAround("Hi. ", "  ", " there."))

    @Test fun `an abbreviation does not end the sentence`() =
        assertEquals("Mr. Smith left early.", sentenceAround("Mr. ", "Smith", " left early. Then."))

    @Test fun `a decimal point does not end the sentence`() =
        assertEquals("It costs 3.5 euros today.", sentenceAround("It costs 3.5 ", "euros", " today."))

    @Test fun `a closing quote after the full stop belongs to the sentence before`() =
        assertEquals("The dog barked.", sentenceAround("\"Go away!\" She said. The ", "dog", " barked."))

    @Test fun `a question mark and an exclamation mark end a sentence`() =
        assertEquals("Who is there?", sentenceAround("Stop! Who is ", "there", "? Nobody."))

    @Test fun `an ellipsis followed by a space ends the sentence`() =
        assertEquals("What now?", sentenceAround("Wait… What ", "now", "?"))

    @Test fun `a selection over several sentences stays whole`() =
        assertEquals("One. Two.", sentenceAround("Zero. ", "One. Two.", " Three."))

    @Test fun `line breaks and runs of spaces become single spaces`() =
        assertEquals("A long line of text.", sentenceAround("A long\n  line ", "of", "\ntext.  Next."))

    @Test fun `a very long sentence is cut to the limit`() {
        val long = "word ".repeat(400)
        assertTrue(sentenceAround(long, "x", long).length in (SENTENCE_MAX_CHARS - 5)..SENTENCE_MAX_CHARS)
    }

    @Test fun `English needs no model of its own`() {
        assertEquals(emptyList(), modelsFor("en", "en"))
        assertEquals(listOf("de"), modelsFor("en", "de"))
        assertEquals(listOf("de"), modelsFor("de", "en"))
    }

    @Test fun `two other languages go through English with two models`() =
        assertEquals(listOf("de", "fr"), modelsFor("de", "fr"))

    @Test fun `the same language needs no model`() =
        assertEquals(emptyList(), modelsFor("sl", "sl"))

    @Test fun `language mode reads its stored form and anything odd is off`() {
        assertEquals(LanguageMode.Off, LanguageMode.parse(null))
        assertEquals(LanguageMode.Off, LanguageMode.parse("future-mode"))
        assertEquals(LanguageMode.Sheet, LanguageMode.parse("sheet"))
        assertEquals(LanguageMode.Bilingual, LanguageMode.parse("bilingual"))
    }

    @Test fun `a pair with English at one end is one hop and any other goes through English`() {
        assertEquals(listOf("en" to "de"), translationHops("en", "de"))
        assertEquals(listOf("de" to "en"), translationHops("de-AT", "EN"))
        assertEquals(listOf("de" to "en", "en" to "fr"), translationHops("de", "fr"))
        assertEquals(emptyList(), translationHops("sl", "sl-SI"))
    }

    @Test fun `the switch is offered when every hop is available or downloadable`() {
        assertTrue(listenPairOffered(listOf("available")))
        assertTrue(listenPairOffered(listOf("downloadable")))
        assertTrue(listenPairOffered(listOf("downloading")))
        assertTrue(listenPairOffered(listOf("available", "downloadable")))
    }

    @Test fun `the switch is hidden when a hop is unavailable or unanswered`() {
        assertFalse(listenPairOffered(listOf("unavailable")))
        assertFalse(listenPairOffered(listOf("available", "unavailable")))
        assertFalse(listenPairOffered(listOf(null)))
        assertFalse(listenPairOffered(listOf("downloadable", null)))
    }

    @Test fun `the switch is hidden for the same language`() =
        assertFalse(listenPairOffered(emptyList()))
}
