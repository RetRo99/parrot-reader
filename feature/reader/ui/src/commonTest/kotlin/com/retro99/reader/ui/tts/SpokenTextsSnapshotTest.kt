package com.retro99.reader.ui.tts

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SpokenTextsSnapshotTest {
    @AfterTest
    fun tearDown() {
        SpokenTexts.testing = null
    }

    @Test
    fun `rule snapshots distinguish lists with matching hash codes`() {
        // "Aa" and "BB" have the same String hash code, so a hash of the rules would take them for one list.
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val first = PronunciationLexicon(InMemoryPreferences()).also { it.save("b", PronunciationRule("Aa", "x"), PronunciationScope.Book) }
        val second = PronunciationLexicon(InMemoryPreferences()).also { it.save("b", PronunciationRule("BB", "x"), PronunciationScope.Book) }

        SpokenTexts.testing = first
        val a = SpokenTexts.snapshot("b")
        SpokenTexts.testing = second
        val b = SpokenTexts.snapshot("b")

        assertNotEquals(a, b)
    }

    @Test
    fun `a snapshot keeps the pronunciation in force when it was taken`() {
        val lexicon = PronunciationLexicon(InMemoryPreferences())
        SpokenTexts.testing = lexicon
        val noRules = SpokenTexts.snapshot("b")
        lexicon.save("b", PronunciationRule("Aa", "x"), PronunciationScope.Book)
        val old = SpokenTexts.snapshot("b")
        assertEquals(old, SpokenTexts.snapshot("b"))
        lexicon.save("b", PronunciationRule("Aa", "y"), PronunciationScope.Book)
        assertEquals("Aa ran", SpokenTexts.spoken("Aa ran", noRules))
        assertEquals("x ran", SpokenTexts.spoken("Aa ran", old))
        assertEquals("y ran", SpokenTexts.spoken("b", "Aa ran"))
    }

    @Test
    fun `chapter matching defers and then reuses text from the original pronunciation snapshot`() {
        val lexicon = PronunciationLexicon(InMemoryPreferences())
        SpokenTexts.testing = lexicon
        lexicon.save("b", PronunciationRule("Aa", "x"), PronunciationScope.Book)
        var sentenceReads = 0
        val sentences = object : AbstractList<TtsSentence>() {
            override val size = 1
            override fun get(index: Int): TtsSentence {
                sentenceReads++
                return TtsSentence(index, null, "Aa ran")
            }
        }
        val chapter = SpokenTexts.forChapter("b", sentences)
        assertEquals(1, chapter.size)
        assertEquals(0, sentenceReads)

        lexicon.save("b", PronunciationRule("Aa", "y"), PronunciationScope.Book)
        assertEquals("x ran", chapter.single())
        assertEquals("x ran", chapter.single())
        assertEquals(1, sentenceReads)
    }
}
