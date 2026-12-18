package com.retro99.reader.ui.tts

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SpokenTextsStampTest {
    @AfterTest
    fun tearDown() {
        SpokenTexts.testing = null
    }

    @Test
    fun `two rule lists whose hash codes collide have different stamps`() {
        // "Aa" and "BB" have the same String hash code, so a hash of the rules would take them for one list.
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val first = PronunciationLexicon(InMemoryPreferences()).also { it.save("b", PronunciationRule("Aa", "x"), PronunciationScope.Book) }
        val second = PronunciationLexicon(InMemoryPreferences()).also { it.save("b", PronunciationRule("BB", "x"), PronunciationScope.Book) }

        SpokenTexts.testing = first
        val a = SpokenTexts.stamp("b")
        SpokenTexts.testing = second
        val b = SpokenTexts.stamp("b")

        assertNotEquals(a, b)
    }

    @Test
    fun `no fixes give an empty stamp and the same fixes the same stamp`() {
        val lexicon = PronunciationLexicon(InMemoryPreferences())
        SpokenTexts.testing = lexicon
        assertEquals("", SpokenTexts.stamp("b"))
        lexicon.save("b", PronunciationRule("Aa", "x"), PronunciationScope.Book)
        assertEquals(SpokenTexts.stamp("b"), SpokenTexts.stamp("b"))
        assertNotEquals("", SpokenTexts.stamp("b"))
    }
}
