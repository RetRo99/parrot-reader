package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pride and Prejudice (the EPUB in iosApp/iosApp/sample-books, as plain text). */
class OovTest {
    private fun count(g2p: KokoroG2p): Map<Source, Int> {
        val counts = HashMap<Source, Int>()
        val book = TestData.text("pride-and-prejudice.txt")
        book.split("\n").forEach { paragraph ->
            g2p.phonemize(paragraph) { _, source -> counts[source] = (counts[source] ?: 0) + 1 }
        }
        return counts
    }

    @Test
    fun underOnePercentReachesTheModelAndTheModelReadsTheRest() {
        val before = count(TestData.usNoModel)
        val total = before.values.sum()
        val missing = before[Source.NONE] ?: 0
        println("P&P words: $total; by source without the model: $before; OOV ${missing * 100.0 / total} %")
        assertTrue(total > 120_000, "book text not read: $total words")
        assertTrue(missing * 100 < total, "OOV before the model: $missing of $total")

        val after = count(TestData.us)
        println("P&P by source with the model: $after")
        assertEquals(0, after[Source.NONE] ?: 0)
    }
}
