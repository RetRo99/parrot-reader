package com.retro99.reader.ui.align

import com.retro99.epub.implementation.narration.NarrationUnit
import com.retro99.reader.domain.align.HeardWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlignGlueTest {

    private val text = ("the captain rode out at dawn with twelve men and found the river frozen so they turned back " +
        "toward the fort where the governor waited for news of the long winter and the little ships that never came " +
        "home again until spring when the ice broke and the first sails showed on the grey water of the bay").split(' ')

    /** Units of 10 words; the text before them is a licence note the narrator never read. */
    private val units = listOf(NarrationUnit("pa-0", "Project Gutenberg licence terms apply")) +
        text.chunked(10).mapIndexed { i, words -> NarrationUnit("pa-${i + 1}", words.joinToString(" ")) }
    private val chapters = listOf(units.take(3), units.drop(3))

    /** One word per 400 ms from 1 s on. */
    private val heard = text.mapIndexed { i, w -> HeardWord(w, 1000L + i * 400L) }

    @Test
    fun `units start at their first word and end where the next unit starts`() {
        val timed = timeUnits(chapters, heard, listOf(1_000_000L))
        assertNull(timed[0][0])
        assertEquals(listOf(1000L, 5000L), timed[0][1]!!.let { listOf(it.beginMs, it.endMs) })
        assertEquals(5000L, timed[0][2]!!.beginMs)
        assertEquals(0, timed[1][0]!!.trackIndex)
    }

    @Test
    fun `the last unit of a file ends at the end of the file`() {
        val timed = timeUnits(chapters, heard, listOf(1_000_000L))
        assertEquals(1_000_000L, timed.last().last()!!.endMs)
    }

    @Test
    fun `times past the end of the first file belong to the second file and count from its start`() {
        val timed = timeUnits(chapters, heard, listOf(10_000L, 500_000L)).flatten()
        // Unit 1 starts at 1 s, unit 2 at 5 s, unit 3 at 9 s, unit 4 at 13 s: the first three are in file 0.
        assertEquals(listOf(0, 0, 0, 1), timed.drop(1).take(4).map { it!!.trackIndex })
        assertEquals(10_000L, timed[3]!!.endMs)
        assertEquals(3_000L, timed[4]!!.beginMs)
    }

    @Test
    fun `nothing heard gives no time to any unit`() {
        assertEquals(chapters.map { c -> c.map { null } }, timeUnits(chapters, emptyList(), listOf(10_000L)))
    }

    @Test
    fun `the result has one list per chapter with one entry per unit`() {
        val timed = timeUnits(chapters, heard, listOf(1_000_000L))
        assertEquals(chapters.map { it.size }, timed.map { it.size })
    }

    @Test
    fun `a first word detached from the rest of its sentence by a long jump is not where the sentence starts`() {
        // "chapter" matched the narrator's outro of the file before, 40 s ahead of "three" and everything after it.
        val book = text.take(10) + listOf("chapter", "three") + text.drop(10).take(10)
        val units = listOf(NarrationUnit("pa-1", text.take(10).joinToString(" ")), NarrationUnit("pa-2", "chapter three"), NarrationUnit("pa-3", text.drop(10).take(10).joinToString(" ")))
        val heard = text.take(10).mapIndexed { i, w -> HeardWord(w, 1000L + i * 400L) } +
            listOf(HeardWord("chapter", 5_500L), HeardWord("three", 45_000L)) +
            text.drop(10).take(10).mapIndexed { i, w -> HeardWord(w, 45_400L + i * 400L) }
        val timed = timeUnits(listOf(units), heard, listOf(1_000_000L))
        assertEquals(book.size, units.sumOf { it.text.split(' ').size })
        assertEquals(45_000L, timed[0][1]!!.beginMs)
    }

    @Test
    fun `a sentence whose words run on into the next file gets a part in each file`() {
        val timed = timeUnits(chapters, heard, listOf(10_000L, 500_000L)).flatten()
        // The third unit says its words at 9.0 to 12.6 s: the first three words in file 0, the rest in file 1.
        val unit = timed[3]!!
        assertEquals(0, unit.trackIndex)
        assertEquals(9_000L to 10_000L, unit.beginMs to unit.endMs)
        val tail = unit.tail!!
        assertEquals(1, tail.trackIndex)
        assertEquals(0L to 3_000L, tail.beginMs to tail.endMs, "the next sentence starts at 13 s, 3 s into file 1")
        assertNull(timed[1]!!.tail)
        assertNull(timed[4]!!.tail)
    }

    /** A file that is silent up to [quietUntilMs] and a loud tone after; remembers where it was read from. */
    /** Loudness of a 1000 s file: speech, quiet in [quietMs] and from 30 s on (so a tenth of it and more is quiet, as in a real reading). */
    private fun loud(vararg quietMs: LongRange) = ByteArray(100_000) { f -> (if (f >= 3_000 || quietMs.any { f * 10L in it }) -60 else -20).toByte() }

    @Test
    fun `a unit followed by a pause ends 90 ms into the pause`() {
        val timed = timeUnits(chapters, heard, listOf(1_000_000L), loudness = listOf(loud(4_800L until 5_000L)))
        assertEquals(listOf(1000L, 4860L), timed[0][1]!!.let { listOf(it.beginMs, it.endMs) })
    }

    @Test
    fun `a unit whose final word was not heard ends 90 ms into the pause before the next unit`() {
        val timed = timeUnits(chapters, heard.filterIndexed { i, _ -> i != 9 }, listOf(1_000_000L), loudness = listOf(loud(4_800L until 5_000L)))
        assertEquals(listOf(1000L, 4860L), timed[0][1]!!.let { listOf(it.beginMs, it.endMs) })
    }

    @Test
    fun `a bare Roman numeral is read as chapter two only when it stands in a block of its own`() {
        val said = heard.take(20) + listOf(HeardWord("chapter", 20_000), HeardWord("two", 20_400)) + text.drop(20).mapIndexed { i, w -> HeardWord(w, 21_000L + i * 400L) }
        fun numeral(ownBlock: Boolean) = timeUnits(listOf(units.take(3) + NarrationUnit("h", "II.", ownBlock) + units.drop(3)), said, listOf(1_000_000L))[0][3]
        assertEquals(20_000L, numeral(ownBlock = true)?.beginMs)
        assertEquals(false, numeral(ownBlock = false)?.beginMs == 20_000L)
    }

    @Test
    fun `the last unit of a chapter ends where the next chapter starts so no player takes the pause for the end of the chapter`() {
        val timed = timeUnits(chapters, heard, listOf(1_000_000L), loudness = listOf(loud(4_800L until 5_000L, 8_800L until 9_000L)))
        assertEquals(9000L, timed[0][2]!!.endMs)
        assertEquals(9000L, timed[1][0]!!.beginMs)
    }

    @Test
    fun `an unread paragraph between two read ones does not stretch the end`() {
        val all = listOf(units.take(4) + NarrationUnit("pa-x", "nobody ever read this paragraph aloud") + units.drop(4))
        // The narrator goes on five seconds late after the fourth unit (its last word starts at 12.6 s).
        val late = heard.mapIndexed { i, w -> if (i < 30) w else HeardWord(w.text, w.startMs + 5_000) }
        val timed = timeUnits(all, late, listOf(1_000_000L), loudness = listOf(loud(12_800L until 18_000L))).flatten()
        assertNull(timed[4])
        assertEquals(12_860L, timed[3]!!.endMs)
        assertEquals(18_000L, timed[5]!!.beginMs)
    }

    @Test
    fun `a file without a loudness curve keeps every end at the next start`() {
        val timed = timeUnits(chapters, heard, listOf(1_000_000L), loudness = listOf(null))
        assertEquals(5000L, timed[0][1]!!.endMs)
    }

    @Test
    fun `the Project Gutenberg end marker gets no time though its words were heard`() {
        val marker = NarrationUnit("pa-end", "*** END OF THE PROJECT GUTENBERG EBOOK THE CAPTAIN OF THE BAY ***")
        val said = "end of the project gutenberg ebook the captain of the bay".split(' ')
        val all = listOf(units.take(4) + marker + units.drop(4))
        val words = heard.take(30) + said.mapIndexed { i, w -> HeardWord(w, 13_000L + i * 400L) } + heard.drop(30).map { HeardWord(it.text, it.startMs + 5_000) }
        val timed = timeUnits(all, words, listOf(1_000_000L)).flatten()
        assertNull(timed[4])
        assertEquals(18_000L, timed[5]!!.beginMs)
    }

    @Test
    fun `the pause finder answers from the loudness of the moment's own file on the audiobook timeline`() {
        val durations = listOf(10_000L, 30_000L)
        val finder = pauseFinder(listOf(ByteArray(1_000) { -20 }, ByteArray(3_000) { if (it < 150) -60 else -20 }), durations)
        val end = finder.pauseEnd(10_700L)
        assertEquals(true, end != null && end in 11_480L..11_500L, "pause end $end")
        assertNull(finder.pauseEnd(25_000L))
        assertNull(pauseFinder(listOf(null, null), durations).pauseEnd(10_700L))
    }
}
