package com.retro99.reader.ui.tts

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** RA-62 review: where a queued chapter's book language comes from. */
class PreparationBookLanguageTest {

    @Test
    fun `a manual job whose cached book file is missing still gets the reader's language`() = runTest {
        var fileRead = false
        val language = preparationBookLanguage(
            manual = true,
            readerLanguage = { "fr" },
            fileLanguage = { fileRead = true; null },
        )
        assertEquals("fr", language)
        assertFalse(fileRead)
    }

    @Test
    fun `a manual job falls back to the book file when the reader has no language`() = runTest {
        val language = preparationBookLanguage(manual = true, readerLanguage = { null }, fileLanguage = { "fr" })
        assertEquals("fr", language)
    }

    @Test
    fun `a stored job takes the language from its own book file`() = runTest {
        val language = preparationBookLanguage(manual = false, readerLanguage = { "en" }, fileLanguage = { "fr" })
        assertEquals("fr", language)
    }
}
