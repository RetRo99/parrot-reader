package com.retro99.reader.domain.align

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Review follow-ups of the accuracy port and QA-BUG-0502 (align-ends, 2026-11-14). */
class AlignFollowUpsTest {

    private val chapter = ("the captain rode out at dawn with twelve men and found the river frozen so they turned back " +
        "toward the fort where the governor waited for news of the long winter and the little ships that never came " +
        "home again until spring when the ice broke and the first sails showed on the grey water of the bay").split(' ')
    private val next = ("curiouser and curiouser cried alice she was so much surprised that for the moment she quite forgot how to speak good english " +
        "now i am opening out like the largest telescope that ever was").split(' ')
    private val outro = "end of part one read by a volunteer".split(' ')
    private val intro = "this is a librivox recording all librivox recordings are in the public domain for more information please visit librivox dot org".split(' ')
    private val sentence = "Powhatan understanding we detained certain savages sent his daughter".split(' ')

    private fun read(words: List<String>, startMs: Long = 0) = words.mapIndexed { i, w -> HeardWord(w, startMs + i * 400L) }

    private fun starts(size: Int, vararg at: Int) = BooleanArray(size).also { for (i in at) it[i] = true }

    @Test
    fun `two guessed starts in one pause do not land on the same moment`() {
        val book = chapter + listOf("Mzilikazi.", "Nebuchadnezzar") + next
        // The chapter's last word is heard at 22.8 s; the two unheard starts are spread to 25.2 s and 27.6 s.
        val heard = read(chapter) + read(next, startMs = 30_000)
        val times = alignWords(
            book, heard, needed = starts(book.size, chapter.size, chapter.size + 1, chapter.size + 2),
            pauses = PauseFinder { if (it in 25_000L..27_650L) 27_700L else null },
        )
        assertEquals(27_680L, times[chapter.size + 1])
        assertTrue(times[chapter.size] < times[chapter.size + 1], "starts ${times[chapter.size]} and ${times[chapter.size + 1]}")
    }

    @Test
    fun `a two word outro before a misheard first word is not taken as the start`() {
        val book = chapter + sentence + next
        val heard = read(chapter) + listOf(HeardWord("the", 23_200), HeardWord("end", 23_600), HeardWord("poetan", 26_000)) +
            read(sentence.drop(1), startMs = 26_400) + read(next, startMs = 40_000)
        assertEquals(26_000L, alignWords(book, heard, needed = starts(book.size, chapter.size))[chapter.size])
    }

    @Test
    fun `a three word outro before a misheard first word is not taken as the start`() {
        val book = chapter + sentence + next
        val heard = read(chapter) + read(listOf("end", "of", "part"), startMs = 23_200) + HeardWord("poetan", 26_000) +
            read(sentence.drop(1), startMs = 26_400) + read(next, startMs = 40_000)
        assertEquals(26_000L, alignWords(book, heard, needed = starts(book.size, chapter.size))[chapter.size])
    }

    @Test
    fun `a heading that is only a Roman numeral starts where the narrator says chapter two`() {
        val book = chapter + listOf("II.") + next
        val heard = read(chapter) + read(outro, startMs = 23_200) + read(intro, startMs = 30_000) +
            listOf(HeardWord("chapter", 40_000), HeardWord("two", 40_400)) + read(next, startMs = 41_000)
        assertEquals(40_000L, alignWords(book, heard, needed = starts(book.size, chapter.size, chapter.size + 1), headings = starts(book.size, chapter.size))[chapter.size])
    }

    @Test
    fun `a one word sentence I inside a paragraph is the word and not chapter one`() {
        val book = chapter + listOf("I.") + next
        val heard = read(chapter) + listOf(HeardWord("i", 23_200)) + read(next, startMs = 25_000)
        assertEquals(23_200L, alignWords(book, heard, needed = starts(book.size, chapter.size, chapter.size + 1))[chapter.size])
    }

    @Test
    fun `a Roman numeral inside a sentence stays the word it looks like`() {
        val book = chapter + "I said so".split(' ') + next
        val heard = read(chapter) + read("i said so".split(' '), startMs = 23_200) + read(next, startMs = 25_000)
        assertEquals(23_200L, alignWords(book, heard, needed = starts(book.size, chapter.size))[chapter.size])
    }

    @Test
    fun `each word reports where its last token was heard`() {
        val book = chapter + next
        val heard = chapter.mapIndexed { i, w -> HeardWord(w, i * 400L, i * 400L + 120) } + read(next, startMs = 30_000)
        val ends = LongArray(book.size) { -1L }
        alignWords(book, heard, ends = ends)
        assertEquals(10 * 400L + 120, ends[10])
    }
}
