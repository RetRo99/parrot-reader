package com.retro99.reader.domain.align

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A sentence start the matcher had to guess, lying in a pause, moves to where the narrator starts speaking again. */
class PauseSnapTest {

    /** 16 kHz audio: a loud tone, silent (a tone 60 dB down) inside each of [quietMs]. */
    private fun audio(totalMs: Int, vararg quietMs: IntRange) = FloatArray(totalMs * 16) { i ->
        val ms = i / 16
        (if (quietMs.any { ms in it }) 0.0003 else 0.3).toFloat() * sin(2 * PI * 220 * i / 16_000).toFloat()
    }

    @Test
    fun `a moment inside a pause gives the moment the narrator speaks again`() {
        val end = pauseEndIn(audio(6_000, 2_000 until 2_800), 16_000, 2_300)
        assertTrue(end != null && end in 2_780L..2_800L, "pause end $end")
    }

    @Test
    fun `a moment inside speech is in no pause`() {
        assertNull(pauseEndIn(audio(6_000, 2_000 until 2_800), 16_000, 1_000))
        assertNull(pauseEndIn(audio(6_000, 2_000 until 2_800), 16_000, 2_900))
    }

    @Test
    fun `a dip shorter than 150 ms is no pause but a longer one is`() {
        val samples = audio(6_000, 2_000 until 2_100, 4_000 until 4_800)
        assertNull(pauseEndIn(samples, 16_000, 2_050))
        assertTrue(pauseEndIn(samples, 16_000, 4_050) != null)
    }

    @Test
    fun `a pause that runs on to the end of the audio has no known end but one before it has`() {
        val samples = audio(6_000, 1_000 until 1_500, 4_000 until 6_000)
        assertNull(pauseEndIn(samples, 16_000, 5_000))
        assertNull(pauseEndIn(FloatArray(0), 16_000, 0))
        assertTrue(pauseEndIn(samples, 16_000, 1_200) != null)
    }

    private val chapter = ("the captain rode out at dawn with twelve men and found the river frozen so they turned back " +
        "toward the fort where the governor waited for news of the long winter and the little ships that never came " +
        "home again until spring when the ice broke and the first sails showed on the grey water of the bay").split(' ')

    /** Word 25 starts a sentence and was not heard at all; the narrator paused before it: word 24 is at 9.6 s, word 26 at 15.4 s, the midpoint 12.5 s. */
    private val heard = chapter.mapIndexedNotNull { i, w -> if (i == 25) null else HeardWord(w, if (i < 25) i * 400L else 5_000L + i * 400L) }
    private val starts = BooleanArray(chapter.size).also { it[25] = true }

    @Test
    fun `a guessed sentence start inside a pause moves to 20 ms before the pause ends`() {
        val asked = ArrayList<Long>()
        val times = alignWords(chapter, heard, needed = starts, pauses = { asked += it; 14_900L })
        assertEquals(listOf(12_500L), asked)
        assertEquals(14_880L, times[25])
        assertEquals(9_600L, times[24])
        assertEquals(15_400L, times[26])
    }

    @Test
    fun `a start the audio aligner timed is still a guess and moves too`() {
        val times = alignWords(chapter, heard, { tokens, before, _, _, _ -> LongArray(tokens.size) { if (it == before) 13_000L else -1L } }, starts, { if (it == 13_000L) 14_900L else null })
        assertEquals(14_880L, times[25])
    }

    @Test
    fun `a guessed start moves only when the pause ends more than 60 ms and at most 2500 ms later`() {
        assertEquals(12_500L, alignWords(chapter, heard, needed = starts, pauses = { 12_560L })[25])
        assertEquals(12_541L, alignWords(chapter, heard, needed = starts, pauses = { 12_561L })[25])
        assertEquals(14_980L, alignWords(chapter, heard, needed = starts, pauses = { 15_000L })[25])
        assertEquals(12_500L, alignWords(chapter, heard, needed = starts, pauses = { 15_001L })[25])
    }

    @Test
    fun `a guessed start moves up to the next matched word and never past it`() {
        // Word 26 was heard at 13 s, so a pause ending at 13.5 s is after it: the sentence cannot start there.
        val early = chapter.mapIndexedNotNull { i, w -> if (i == 25) null else HeardWord(w, if (i < 25) i * 400L else if (i == 26) 13_000L else 5_000L + i * 400L) }
        assertEquals(11_300L, alignWords(chapter, early, needed = starts, pauses = { 13_500L })[25])
        assertEquals(12_980L, alignWords(chapter, early, needed = starts, pauses = { 13_000L })[25])
    }

    @Test
    fun `only guessed sentence starts are looked up and not matched or heard-paired ones`() {
        val asked = ArrayList<Long>()
        // Word 25 was misheard (the heard word in its place times it), word 30 was heard right, word 40 was not heard at all.
        val misheard = chapter.mapIndexedNotNull { i, w -> if (i == 40) null else HeardWord(if (i == 25) "xqz" else w, if (i < 25) i * 400L else 5_000L + i * 400L) }
        val times = alignWords(chapter, misheard, needed = BooleanArray(chapter.size).also { it[25] = true; it[30] = true; it[40] = true }, pauses = { asked += it; it + 100 })
        assertEquals(listOf(21_000L), asked)
        assertEquals(listOf(15_000L, 17_000L, 21_080L), listOf(times[25], times[30], times[40]))
    }

    @Test
    fun `a word of several spoken words keeps the moved time of its first one`() {
        // "1607" is said "sixteen oh seven": none was heard, their guesses are 10.95, 12.3 and 13.65 s, and the pause ends at 13 s, after the guess for "oh".
        val book = chapter.take(25) + "1607" + chapter.drop(25)
        val spoken = chapter.mapIndexed { i, w -> HeardWord(w, if (i < 25) i * 400L else 5_000L + i * 400L) }
        val times = alignWords(book, spoken, needed = BooleanArray(book.size).also { it[25] = true }, pauses = { if (it == 10_950L) 13_000L else null })
        assertEquals(12_980L, times[25])
    }
}
