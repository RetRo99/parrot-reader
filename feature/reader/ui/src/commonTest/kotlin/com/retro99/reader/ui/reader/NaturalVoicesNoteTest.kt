package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** What the Natural voices section tells a reader of a Slovenian (or other) book. */
class NaturalVoicesNoteTest {

    @Test
    fun `an English book gets the plain intro`() {
        assertEquals(NaturalVoicesNote.Intro, naturalVoicesNote("en"))
    }

    @Test
    fun `a Slovenian book is told Supertonic reads it in Slovenian`() {
        assertEquals(NaturalVoicesNote.BookLanguage, naturalVoicesNote("sl", slovenian = true))
    }

    @Test
    fun `every other small language the pack speaks gets the same note`() {
        for (code in listOf("hr", "cs", "sk", "lv", "lt", "et", "hu", "fi", "bg", "ro", "pl", "uk", "da", "sv", "el")) {
            assertEquals(NaturalVoicesNote.BookLanguage, naturalVoicesNote(code), "language $code")
        }
    }

    @Test
    fun `a language no natural pack speaks still says English only`() {
        for (code in listOf("zh", "sq", "is", "ca", "xx")) {
            assertEquals(NaturalVoicesNote.EnglishOnly, naturalVoicesNote(code), "language $code")
        }
    }

    @Test
    fun `a Slovenian book names artur when it is switched on and keeps the old note otherwise`() {
        assertEquals(NaturalVoicesNote.SlovenianArtur, naturalVoicesNote("sl", artur = true))
        assertEquals(NaturalVoicesNote.EnglishOnly, naturalVoicesNote("sl", artur = false))
        assertEquals(NaturalVoicesNote.BookLanguage, naturalVoicesNote("sl", slovenian = true, artur = true))
        assertEquals(NaturalVoicesNote.Intro, naturalVoicesNote("en", artur = true))
    }
}
