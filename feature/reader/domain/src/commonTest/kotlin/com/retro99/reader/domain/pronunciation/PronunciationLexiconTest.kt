package com.retro99.reader.domain.pronunciation

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PronunciationLexiconTest {
    private val preferences = InMemoryPreferences()
    private val lexicon = PronunciationLexicon(preferences)
    private val rule = PronunciationRule("Hermione", "her-MY-oh-nee")

    @Test
    fun `a book rule applies to its book alone`() {
        lexicon.save("a", rule, PronunciationScope.Book)
        assertEquals("her-MY-oh-nee ran", lexicon.spoken("a", "Hermione ran"))
        assertEquals("Hermione ran", lexicon.spoken("b", "Hermione ran"))
    }

    @Test
    fun `a series rule reaches every book of the series and no other`() {
        lexicon.rememberSeries("a", listOf("series:harry potter"))
        lexicon.rememberSeries("b", listOf("series:harry potter"))
        lexicon.rememberSeries("c", listOf("series:other"))
        lexicon.save("a", rule, PronunciationScope.Series)
        assertEquals("her-MY-oh-nee", lexicon.spoken("b", "Hermione"))
        assertEquals("Hermione", lexicon.spoken("c", "Hermione"))
        assertEquals("Hermione", lexicon.spoken("d", "Hermione"))
    }

    @Test
    fun `an all-books rule reaches every book`() {
        lexicon.save("a", rule, PronunciationScope.All)
        assertEquals("her-MY-oh-nee", lexicon.spoken("zzz", "Hermione"))
    }

    @Test
    fun `the book beats the series and the series beats all for one word`() {
        lexicon.rememberSeries("a", listOf("series:s"))
        lexicon.save("a", PronunciationRule("Hermione", "all"), PronunciationScope.All)
        assertEquals("all", lexicon.spoken("a", "Hermione"))
        lexicon.save("a", PronunciationRule("hermione", "series"), PronunciationScope.Series)
        assertEquals("series", lexicon.spoken("a", "Hermione"))
        lexicon.save("a", PronunciationRule("HERMIONE", "book"), PronunciationScope.Book)
        assertEquals("book", lexicon.spoken("a", "Hermione"))
        assertEquals(listOf(PronunciationScope.Book), lexicon.rulesFor("a").map { it.scope })
    }

    @Test
    fun `saving a word again replaces its rule and removing deletes it`() {
        lexicon.save("a", rule, PronunciationScope.Book)
        lexicon.save("a", PronunciationRule("hermione", "new"), PronunciationScope.Book)
        assertEquals(1, lexicon.rulesFor("a").size)
        assertEquals("new", lexicon.spoken("a", "Hermione"))
        lexicon.remove("a", "HERMIONE", PronunciationScope.Book)
        assertTrue(lexicon.rulesFor("a").isEmpty())
        assertEquals("Hermione", lexicon.spoken("a", "Hermione"))
    }

    @Test
    fun `an empty word or sound saves nothing`() {
        lexicon.save("a", PronunciationRule("  ", "x"), PronunciationScope.Book)
        lexicon.save("a", PronunciationRule("x", " "), PronunciationScope.Book)
        assertTrue(lexicon.rulesFor("a").isEmpty())
    }

    @Test
    fun `a book without a series cannot hold a series rule`() {
        lexicon.save("a", rule, PronunciationScope.Series)
        assertTrue(lexicon.rulesFor("a").isEmpty())
    }

    @Test
    fun `rules are read afresh after a change made elsewhere`() {
        lexicon.save("a", rule, PronunciationScope.Book)
        assertEquals("her-MY-oh-nee", lexicon.spoken("a", "Hermione"))
        PronunciationLexicon(preferences).remove("a", "Hermione", PronunciationScope.Book)
        assertEquals("Hermione", lexicon.spoken("a", "Hermione"))
    }

    @Test
    fun `a series fix reaches a book that was never opened once the library has named its series`() = runTest {
        lexicon.rememberSeries("opened", listOf("series:s"))
        lexicon.save("opened", rule, PronunciationScope.Series)
        assertEquals("Hermione", lexicon.spoken("never-opened", "Hermione"))

        var asked = 0
        lexicon.ensureSeries("never-opened") { asked++; listOf("series:s") }
        lexicon.ensureSeries("never-opened") { asked++; listOf("series:s") }

        assertEquals("her-MY-oh-nee", lexicon.spoken("never-opened", "Hermione"))
        assertEquals(1, asked, "the library is asked once")
    }

    @Test
    fun `a library that cannot answer is asked again and a book without a series is remembered as such`() = runTest {
        var asked = 0
        lexicon.ensureSeries("a") { asked++; null }
        lexicon.ensureSeries("a") { asked++; emptyList() }
        lexicon.ensureSeries("a") { asked++; listOf("series:s") }

        assertEquals(2, asked, "null is asked again, an empty answer is final")
        assertEquals(false, lexicon.hasSeries("a"))
    }

    @Test
    fun `narrowing an all-books fix keeps it for the other books`() {
        val global = ScopedPronunciationRule(rule, PronunciationScope.All)
        lexicon.save("a", rule, PronunciationScope.All)

        lexicon.replace("a", global, PronunciationRule("Hermione", "here"), PronunciationScope.Book)

        assertEquals("here", lexicon.spoken("a", "Hermione"))
        assertEquals("her-MY-oh-nee", lexicon.spoken("other", "Hermione"), "the all-books fix stays for every other book")
    }

    @Test
    fun `editing at the same reach replaces the fix and widening drops the narrower one`() {
        lexicon.save("a", rule, PronunciationScope.Book)
        val book = ScopedPronunciationRule(rule, PronunciationScope.Book)

        lexicon.replace("a", book, PronunciationRule("Hermione", "new"), PronunciationScope.Book)
        assertEquals(listOf("new"), lexicon.rulesFor("a").map { it.rule.sounds })

        lexicon.replace("a", ScopedPronunciationRule(PronunciationRule("Hermione", "new"), PronunciationScope.Book), rule, PronunciationScope.All)
        assertEquals(listOf(PronunciationScope.All), lexicon.rulesFor("a").map { it.scope })
    }
}
