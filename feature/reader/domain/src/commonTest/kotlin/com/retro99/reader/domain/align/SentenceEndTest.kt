package com.retro99.reader.domain.align

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a sentence's clip ends: the first silence after its last heard word, or the next sentence's start (bake-off 2026-11-14, section 2). */
class SentenceEndTest {

    /** A loudness curve from runs of ms: speech at -20 dB, quiet at -60 dB. */
    private fun curve(vararg runs: Pair<Int, Boolean>) = runs.flatMap { (ms, loud) -> List(ms / 10) { (if (loud) -20 else -60).toByte() } }.toByteArray()

    private val silences = intArrayOf(5_000, 9_000)

    @Test
    fun `loudness is the level of every 10 ms in decibels`() {
        val db = loudness(FloatArray(16_000) { i -> if (i < 8_000) 0.1f * sin(2 * PI * 220 * i / 16_000).toFloat() else 0f }, 16_000)
        assertEquals(100, db.size)
        assertTrue(db[10] in -24..-22, "a sine of 0.1 is about -23 dB: ${db[10]}")
        assertEquals(-91, db[80].toInt())
    }

    @Test
    fun `silences are quiet runs of 60 ms or more and a click inside one does not split it`() {
        val db = curve(1_000 to true, 300 to false, 30 to true, 300 to false, 1_000 to true, 40 to false, 1_000 to true)
        assertEquals(listOf(1_000), silenceStarts(db).toList())
    }

    @Test
    fun `a sentence followed by a pause ends 60 ms into the pause`() =
        assertEquals(5_060L, sentenceEnd(silences, startMs = 2_000, lastTokenMs = 4_700, limitMs = 5_800))

    @Test
    fun `a sentence that runs into the next ends where the next starts`() =
        assertEquals(4_900L, sentenceEnd(silences, startMs = 2_000, lastTokenMs = 4_700, limitMs = 4_900))

    @Test
    fun `the end never passes the start of the next sentence`() =
        assertEquals(5_030L, sentenceEnd(silences, startMs = 2_000, lastTokenMs = 4_700, limitMs = 5_030))

    @Test
    fun `with no silence within a second of the last heard word the sentence ends at the last pause before the next one`() {
        assertEquals(5_060L, sentenceEnd(silences, startMs = 2_000, lastTokenMs = 3_900, limitMs = 8_000))
        assertEquals(7_060L, sentenceEnd(intArrayOf(5_000, 7_000, 9_000), startMs = 2_000, lastTokenMs = 3_900, limitMs = 8_000))
    }

    @Test
    fun `with no silence at all between the last heard word and the next sentence the end is the next start`() =
        assertEquals(8_000L, sentenceEnd(intArrayOf(3_000, 9_000), startMs = 2_000, lastTokenMs = 3_900, limitMs = 8_000))

    @Test
    fun `a pause that begins within one speech frame before the last token is the end of the sentence`() {
        // The last token is stamped to a 40 ms frame of the speech model and the level may already be quiet by then (Peter Pan: 6 of 37 clips that kept running).
        assertEquals(5_060L, sentenceEnd(silences, startMs = 2_000, lastTokenMs = 5_030, limitMs = 5_800))
        assertEquals(5_800L, sentenceEnd(silences, startMs = 2_000, lastTokenMs = 5_100, limitMs = 5_800), "a silence 100 ms before the last token lies inside the sentence")
    }

    @Test
    fun `a one word sentence does not end before it starts`() =
        assertEquals(5_050L, sentenceEnd(intArrayOf(4_900), startMs = 5_000, lastTokenMs = 4_920, limitMs = 6_000))

    @Test
    fun `a sentence whose final word was not heard ends 60 ms into the last pause before the next sentence`() =
        assertEquals(5_060L, sentenceEndBeforeNext(intArrayOf(1_000, 3_000, 5_000, 9_000), startMs = 2_000, lastWordMs = 2_400, limitMs = 5_800))

    @Test
    fun `without a pause after its last heard word such a sentence ends where the next starts`() =
        assertEquals(5_800L, sentenceEndBeforeNext(intArrayOf(1_000, 3_000, 9_000), startMs = 2_000, lastWordMs = 3_400, limitMs = 5_800))

    @Test
    fun `a pause is found on the loudness curve`() {
        val db = curve(2_000 to true, 500 to false, 2_000 to true)
        assertEquals(2_490L, pauseEndIn(db, 2_200))
        assertNull(pauseEndIn(db, 1_000))
    }
}
