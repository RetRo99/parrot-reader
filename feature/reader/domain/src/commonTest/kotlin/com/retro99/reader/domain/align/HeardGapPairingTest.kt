package com.retro99.reader.domain.align

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A sentence whose first word no heard word matched: the speech model still heard something in its place, and that word's time is
 * the sentence's start. The cases are the real misses of the accuracy study (docs/manual-qa-evidence/2026-11-14/align-accuracy-study).
 */
class HeardGapPairingTest {

    private val chapter = ("the captain rode out at dawn with twelve men and found the river frozen so they turned back " +
        "toward the fort where the governor waited for news of the long winter and the little ships that never came " +
        "home again until spring when the ice broke and the first sails showed on the grey water of the bay").split(' ')
    private val next = ("curiouser and curiouser cried alice she was so much surprised that for the moment she quite forgot how to speak good english " +
        "now i am opening out like the largest telescope that ever was").split(' ')
    private val outro = "end of part one read by a volunteer".split(' ')
    private val intro = "this is a librivox recording all librivox recordings are in the public domain for more information please visit librivox dot org".split(' ')

    private fun read(words: List<String>, startMs: Long = 0) = words.mapIndexed { i, w -> HeardWord(w, startMs + i * 400L) }

    private fun starts(size: Int, vararg at: Int) = BooleanArray(size).also { for (i in at) it[i] = true }

    @Test
    fun `a misheard first word of a sentence takes the time of the heard word in its place`() {
        val sentence = "Powhatan understanding we detained certain savages sent his daughter".split(' ')
        val book = chapter + sentence + next
        // The narrator pauses before the sentence: the midpoint of the neighbours lies in the silence, 1.5 s early.
        val heard = read(chapter) + HeardWord("poetan", 26_000) + read(sentence.drop(1), startMs = 26_400) + read(next, startMs = 40_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(26_000L, times[chapter.size])
    }

    @Test
    fun `a heading read after the narrators outro and intro starts on its first word and the contents line gets no time`() {
        val contents = "Contents Chapter II. THE SHADOW".split(' ') // the heading is printed twice, so its four words are no anchor
        val heading = "Chapter II. THE SHADOW".split(' ')
        val book = contents + chapter + heading + next
        val heard = read(chapter) + read(listOf("chapter", "one") + outro, startMs = 25_000) + read(intro, startMs = 30_000) +
            read("chapter two the shadow".split(' '), startMs = 50_000) + read(next, startMs = 60_000)
        val at = contents.size + chapter.size
        val times = alignWords(book, heard, needed = starts(book.size, 0, 1, 3, at, at + 2))
        assertEquals(50_000L, times[at], "Chapter II. must start on the word chapter")
        assertTrue(times.take(contents.size).all { it == -1L }, "contents line: ${times.take(contents.size)}")
    }

    @Test
    fun `the first sentence after an intro starts on its first word when a name in it was misheard`() {
        val sentence = "Two of Powhatan's sons who were present expressed a desire".split(' ')
        val book = chapter + sentence + next
        val heard = read(chapter) + read(listOf("end", "of", "part", "two") + outro.drop(4), startMs = 25_000) + read(intro + listOf("part", "three"), startMs = 30_000) +
            read("two of pauhatton's sons who were present expressed a desire".split(' '), startMs = 50_000) + read(next, startMs = 60_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(50_000L, times[chapter.size], "the sentence must start on two and not on sons")
    }

    @Test
    fun `a sentence with a misheard first word and a dropped word before the narrators outro starts on the misheard word`() {
        val sentence = "Passepartout remained alone in the house in Saville Row".split(' ')
        val book = chapter + sentence + next
        val heard = read(chapter) + read("posparou remained alone the house in svile row".split(' '), startMs = 26_000) +
            read(listOf("chapter", "one") + outro + intro, startMs = 30_000) + read(next, startMs = 60_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(26_000L, times[chapter.size], "the sentence must start on its first word and not on the house")
    }

    @Test
    fun `the walk back from the next matched word steps over one word the model dropped`() {
        val sentence = "Ashore they went".split(' ')
        val book = chapter + sentence + next
        val heard = read(chapter) + read(outro + intro, startMs = 25_000) + read(listOf("ashore", "went"), startMs = 50_000) + read(next, startMs = 60_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(50_000L, times[chapter.size])
    }

    @Test
    fun `the walk back from the next matched word steps over one extra word the model heard`() {
        val sentence = "Ashore went".split(' ')
        val book = chapter + sentence + next
        val heard = read(chapter) + read(outro + intro, startMs = 25_000) + read(listOf("ashore", "uh", "went"), startMs = 50_000) + read(next, startMs = 60_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(50_000L, times[chapter.size])
    }

    @Test
    fun `a contraction the model heard as two words starts on the first of them`() {
        val sentence = "I'm sure those are not the right words".split(' ')
        val book = chapter + sentence + next
        val heard = read(chapter) + read("i am sure those are not the right words".split(' '), startMs = 26_000) + read(next, startMs = 40_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(26_000L, times[chapter.size])
    }

    @Test
    fun `two words the model heard as a contraction start on the contraction`() {
        val sentence = "I am sure those are not the right words".split(' ')
        val book = chapter + sentence + next
        val heard = read(chapter) + read("i'm sure those are not the right words".split(' '), startMs = 26_000) + read(next, startMs = 40_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertEquals(26_000L, times[chapter.size])
    }

    @Test
    fun `sentences of a paragraph nobody read get no time`() {
        val added = "The editor adds a note here. It was never read aloud by anyone at all".split(' ')
        val book = chapter.take(40) + added + chapter.drop(40)
        val times = alignWords(book, read(chapter), needed = starts(book.size, 40, 46))
        assertTrue(added.indices.all { times[40 + it] == -1L }, times.slice(40 until 40 + added.size).toString())
        assertEquals(chapter.indices.map { it * 400L }.take(40), times.take(40))
    }

    @Test
    fun `a sentence nobody read gets no time from heard words that are unlike it`() {
        val added = "Footnote seven concerns the printing".split(' ')
        val book = chapter + added + next
        // Between the two read texts the narrator says something else: three words, none like the added sentence.
        val heard = read(chapter) + read(outro + intro, startMs = 25_000) + read(next, startMs = 60_000)
        val times = alignWords(book, heard, needed = starts(book.size, chapter.size))
        assertTrue(added.indices.all { times[chapter.size + it] == -1L }, times.slice(chapter.size until chapter.size + added.size).toString())
    }

    @Test
    fun `front matter before the first read word gets no time from the narrators intro`() {
        val front = "Contents Chapter I. The Captain Chapter II. The River".split(' ')
        val book = front + chapter
        val heard = read(listOf("chapter", "one", "of", "the", "story") + intro, startMs = 0) + read(chapter, startMs = 30_000)
        val times = alignWords(book, heard, needed = starts(book.size, 0, 1, 3, 5, 7, front.size))
        assertTrue(times.take(front.size).all { it == -1L }, times.take(front.size).toString())
        assertEquals(30_000L, times[front.size])
    }

    @Test
    fun `a sentence start the heard words place is not offered to the aligner`() {
        var calls = 0
        val heard = chapter.mapIndexed { i, w -> HeardWord(if (i == 25) "xqz" else w, if (i < 25) i * 400L else 5_000L + i * 400L) }
        val times = alignWords(chapter, heard, { tokens, _, _, _, _ -> calls++; LongArray(tokens.size) { 9_700L } }, starts(chapter.size, 25))
        assertEquals(0, calls)
        assertEquals(15_000L, times[25])
    }

    @Test
    fun `without sentence starts nothing is paired`() {
        val heard = chapter.mapIndexed { i, w -> HeardWord(if (i == 25) "xqz" else w, if (i < 25) i * 400L else 5_000L + i * 400L) }
        assertEquals((24 * 400L + 15_400L) / 2, alignWords(chapter, heard)[25])
    }
}
