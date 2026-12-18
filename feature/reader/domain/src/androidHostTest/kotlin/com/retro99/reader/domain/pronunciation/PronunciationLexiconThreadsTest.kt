package com.retro99.reader.domain.pronunciation

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

class PronunciationLexiconThreadsTest {
    @Test
    fun `reading from several threads while rules change never fails`() {
        val lexicon = PronunciationLexicon(InMemoryPreferences())
        lexicon.save("a", PronunciationRule("Hermione", "v"), PronunciationScope.Book)
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val readers = (1..4).map {
            thread { runCatching { repeat(2000) { lexicon.spoken("a", "Hermione ran") } }.onFailure { failures += it } }
        }
        repeat(200) { lexicon.save("a", PronunciationRule("Hermione", "v$it"), PronunciationScope.Book) }
        readers.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), failures)
        assertEquals("v199 ran", lexicon.spoken("a", "Hermione ran"))
    }
}
