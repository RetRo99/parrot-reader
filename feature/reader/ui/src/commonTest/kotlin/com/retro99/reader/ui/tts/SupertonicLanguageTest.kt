package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

/** RA-62: the book's BCP 47 language picks Supertonic's language tag and its text rules. */
class SupertonicLanguageTest {

    @Test
    fun `the primary subtag of a supported language is its code`() {
        assertEquals("en", supertonicLanguage("en"))
        assertEquals("en", supertonicLanguage("en-GB"))
        assertEquals("en", supertonicLanguage("EN-gb"))
        assertEquals("fr", supertonicLanguage("fr"))
        assertEquals("fr", supertonicLanguage("FR"))
        assertEquals("pt", supertonicLanguage("pt-BR"))
        assertEquals("es", supertonicLanguage(" es-419 "))
        assertEquals("de", supertonicLanguage("de-DE"))
        assertEquals("fr", supertonicLanguage("fre"))
        assertEquals("fr", supertonicLanguage("French"))
        assertEquals("en", supertonicLanguage("fil"))
    }

    @Test
    fun `an unknown or unsupported language is English as before`() {
        assertEquals("en", supertonicLanguage(null))
        assertEquals("en", supertonicLanguage(""))
        assertEquals("en", supertonicLanguage("   "))
        assertEquals("en", supertonicLanguage("zh"))
        assertEquals("en", supertonicLanguage("zh-Hant-TW"))
        assertEquals("en", supertonicLanguage("xx"))
    }

    @Test
    fun `only a non-English Supertonic book carries a key language`() {
        assertEquals("fr", supertonicKeyLanguage("supertonic:3", "fr-CA"))
        assertEquals(null, supertonicKeyLanguage("supertonic:3", "en-US"))
        assertEquals(null, supertonicKeyLanguage("supertonic:3", null))
        assertEquals(null, supertonicKeyLanguage("supertonic:3", "zh"))
        assertEquals(null, supertonicKeyLanguage("kokoro:ff_siwis", "fr"))
        assertEquals(null, supertonicKeyLanguage("system:fr-FR", "fr"))
        assertEquals(null, supertonicKeyLanguage(null, "fr"))
    }

    @Test
    fun `a French book reaches the model with its own tag and its numbers as written`() {
        val engine = FakeSupertonic()

        engine.tts.generate(FRENCH, 0, 1f, steps = 1, language = supertonicLanguage("fr-FR"))

        assertEquals(listOf("<fr>$FRENCH</fr>"), engine.texts())
    }

    @Test
    fun `an English book and a book with no language still get the English rules`() {
        val engine = FakeSupertonic()

        engine.tts.generate(ENGLISH, 0, 1f, steps = 1, language = supertonicLanguage("en-GB"))
        engine.tts.generate(ENGLISH, 0, 1f, steps = 1, language = supertonicLanguage(null))

        val cleaned = "<en>The war lasted from nineteen fourteen to nineteen eighteen.</en>"
        assertEquals(listOf(cleaned, cleaned), engine.texts())
    }

    @Test
    fun `a Slovenian book reaches the model with its numbers as Slovenian words`() {
        val engine = FakeSupertonic()

        engine.tts.generate("Imam 25 knjig.", 0, 1f, steps = 1, language = supertonicLanguage("sl-SI", slovenian = true))

        assertEquals(listOf("<sl>Imam petindvajset knjig.</sl>"), engine.texts())
    }

    @Test
    fun `a Croatian book keeps its digits as written`() {
        val engine = FakeSupertonic()

        engine.tts.generate("Imam 25 knjiga.", 0, 1f, steps = 1, language = supertonicLanguage("hr"))

        assertEquals(listOf("<hr>Imam 25 knjiga.</hr>"), engine.texts())
    }

    @Test
    fun `every language Supertonic speaks is recognised by isSupertonicLanguage`() {
        assertEquals(true, isSupertonicLanguage("sl", slovenian = true))
        assertEquals(true, isSupertonicLanguage("sl-SI", slovenian = true))
        assertEquals(true, isSupertonicLanguage("Slovenian", slovenian = true))
        assertEquals(true, isSupertonicLanguage("hr"))
        assertEquals(true, isSupertonicLanguage("en-GB"))
        assertEquals(false, isSupertonicLanguage("zh"))
        assertEquals(false, isSupertonicLanguage(null))
        assertEquals(false, isSupertonicLanguage(""))
    }

    private companion object {
        const val FRENCH = "La guerre de 1914 fut longue."
        const val ENGLISH = "The war lasted from 1914 to 1918."
    }
}
