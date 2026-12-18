package com.retro99.g2p

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The golden list (300 words, 50 sentences: names, numbers, inflections, heteronyms) against
 * misaki's own output, recorded once by tools/g2p/record_golden.py. misaki without espeak
 * leaves some words unread ("❓"); those are not compared.
 */
class GoldenTest {
    private val rows = TestData.fixture("golden-us.tsv").lines().filter { it.isNotBlank() }.map { it.split('\t') }

    @Test
    fun words() {
        val compared = rows.filter { it[0] == "word" && "❓" !in it[2] }
        val misses = compared.filter { (_, input, expected) -> TestData.us.phonemize(input) != expected }
        val rate = 100.0 * (compared.size - misses.size) / compared.size
        println("golden words: ${compared.size - misses.size} of ${compared.size} match misaki ($rate %)")
        misses.forEach { (_, input, expected) -> println("  $input: misaki $expected, ours ${TestData.us.phonemize(input)}") }
        assertTrue(rate >= WORD_RATE, "word match rate $rate % < $WORD_RATE %")
    }

    @Test
    fun sentences() {
        val sentences = rows.filter { it[0] == "sentence" }
        var exact = 0
        var compared = 0
        var sameWords = 0
        var words = 0
        for ((_, input, expected) in sentences) {
            val ours = TestData.us.phonemize(input)
            val a = expected.split(' ')
            val b = ours.split(' ')
            if (a.size == b.size) {
                a.indices.filter { "❓" !in a[it] }.forEach { i -> words++; if (a[i] == b[i]) sameWords++ }
            }
            if ("❓" in expected) continue
            compared++
            if (ours == expected) exact++ else println("  $input\n    misaki $expected\n    ours   $ours")
        }
        val wordRate = 100.0 * sameWords / words
        println("golden sentences: $exact of $compared exact; words inside: $sameWords of $words ($wordRate %)")
        assertTrue(wordRate >= SENTENCE_WORD_RATE, "sentence word match rate $wordRate % < $SENTENCE_WORD_RATE %")
    }

    private companion object {
        const val WORD_RATE = 94.0
        const val SENTENCE_WORD_RATE = 97.0
    }
}
