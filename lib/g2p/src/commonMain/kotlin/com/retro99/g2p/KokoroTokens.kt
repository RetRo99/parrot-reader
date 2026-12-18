package com.retro99.g2p

/**
 * Kokoro v1.0's `tokens.txt` (one "symbol id" per line; the space symbol is a line
 * starting with a space) as a phoneme -> token id table.
 */
class KokoroTokens(tokensTxt: String) {
    private val ids: Map<Char, Int> = tokensTxt.lineSequence()
        .filter { it.length >= 3 }
        .associate { line ->
            val symbol = line.substringBeforeLast(' ')
            require(symbol.length == 1) { "tokens.txt: one symbol per line expected, got '$line'" }
            symbol[0] to line.substringAfterLast(' ').trim().toInt()
        }

    /**
     * The token ids of a phoneme string from [KokoroG2p.phonemize]. Symbols the model does
     * not know are skipped. The model input also needs a 0 at each end; that padding is
     * the caller's (the synthesizer's) job.
     */
    fun ids(phonemes: String): IntArray = phonemes.mapNotNull { ids[it] }.toIntArray()
}
