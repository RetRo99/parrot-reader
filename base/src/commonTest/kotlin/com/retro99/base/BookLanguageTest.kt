package com.retro99.base

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookLanguageTest {
    @Test
    fun `tags become their two-letter code`() {
        mapOf(
            "en" to "en", "en-GB" to "en", "EN_us" to "en", "eng" to "en", "English" to "en",
            "fre" to "fr", "fra" to "fr", "fr-CA" to "fr", "ger" to "de", "deu-AT" to "de",
            "spa" to "es", " sl-SI " to "sl", "slv" to "sl", "chi" to "zh", "zh-Hant-TW" to "zh",
        ).forEach { (tag, code) -> assertEquals(code, bookLanguageCode(tag), "for '$tag'") }
    }

    @Test
    fun `native and free-text language names become their code`() {
        listOf(
            "Español" to "es", "Français" to "fr", "English (US)" to "en", "Norwegian Bokmål" to "no",
            "italiano" to "it", "Português" to "pt", "Nederlands" to "nl",
        ).forEach { (tag, code) -> assertEquals(code, bookLanguageCode(tag), "for '$tag'") }
    }

    @Test
    fun `three-letter codes with no twin stay as they are`() {
        assertEquals("fil", bookLanguageCode("fil"))
        assertEquals("ast", bookLanguageCode("ast"))
        assertEquals("enochian", bookLanguageCode("enochian"))
    }

    @Test
    fun `blank is no language`() {
        assertNull(bookLanguageCode(null))
        assertNull(bookLanguageCode(""))
        assertNull(bookLanguageCode("   "))
    }

    @Test
    fun `english tags are recognised`() {
        listOf("en", "en-GB", "EN_us", "eng", "english").forEach { assertTrue(isEnglish(it), it) }
        listOf(null, "", "sl", "de", "enochian", "fre").forEach { assertFalse(isEnglish(it), "$it") }
    }
}
