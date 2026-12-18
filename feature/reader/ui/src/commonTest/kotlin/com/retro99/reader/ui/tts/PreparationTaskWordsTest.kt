package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * RA-19: iOS's "Preparing …" task shows the app's strings (read with their placeholders kept),
 * not English written into Swift.
 */
class PreparationTaskWordsTest {
    // As the app's strings come back from FillableString.load: placeholders kept as %n$s.
    private val words = PreparationTaskWords(
        plainTitle = "Kapitel wird vorbereitet",
        namedTitle = FillableString("%1\$s wird vorbereitet"),
        starting = "Startet",
        progressWords = FillableString("%1\$s von %2\$s Sätzen"),
    )

    @Test
    fun `the title names the chapter when it has one`() {
        assertEquals("Kapitel 4 wird vorbereitet", words.title("Kapitel 4"))
        assertEquals("Kapitel wird vorbereitet", words.title(null))
        assertEquals("Kapitel wird vorbereitet", words.title(""))
    }

    @Test
    fun `progress counts sentences in the app's words`() {
        assertEquals("12 von 40 Sätzen", words.progress(12, 40))
    }

    @Test
    fun `a string is filled at every placeholder`() {
        assertEquals("a – b", FillableString("%1\$s – %2\$s").fill("a", "b"))
    }
}
