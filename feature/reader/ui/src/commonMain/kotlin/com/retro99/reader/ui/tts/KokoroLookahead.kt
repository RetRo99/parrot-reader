package com.retro99.reader.ui.tts

/**
 * The sentence the web's Kokoro makes next (WebTtsController): the first from [from] to [ahead]
 * past it, up to [lastIndex], that is not [made] yet and has no [prepared] audio; null when none.
 */
internal fun nextKokoroSentence(from: Int, ahead: Int, lastIndex: Int, made: Set<Int>, prepared: (Int) -> Boolean): Int? =
    (from..minOf(from + ahead, lastIndex)).firstOrNull { it !in made && !prepared(it) }

/** The [made] sentences more than [behind] before [at]: their audio is let go, and a skip back makes it again. */
internal fun kokoroSentencesToDrop(at: Int, behind: Int, made: Set<Int>): List<Int> = made.filter { it < at - behind }
