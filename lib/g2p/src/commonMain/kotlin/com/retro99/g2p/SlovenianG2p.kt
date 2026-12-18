package com.retro99.g2p

/**
 * Slovenian text -> the IPA symbols and stress marks Piper's `sl_SI-artur-medium` was trained on
 * (espeak-style: ˈ before the stressed vowel, ː on it, ʋ, w, ʎ, ɲ, ə ...). Our own rules, written from Slovenian
 * orthoepy; no espeak-ng code or rule table is used or shipped (it is GPL-3). espeak-ng ran only on a Mac, as a
 * test oracle, to measure the match (docs/sl-artur-report.txt, tools/sl-artur/espeak_compare.py).
 *
 * Stress: lexical in Slovenian, here by rule only (no lexicon is shipped; the owner heard the rules-only voice and
 * found it as good as the lexicon one): penultimate syllable, last syllable for verb forms in -il -al -ol (-el from
 * three syllables), a few clitics unstressed.
 *
 * Numbers must already be spelled out ([SlovenianNumbers] in the reader's text step).
 */
class SlovenianG2p {

    private class Seg(var p: String, val kind: Char)

    private class Word(var phones: MutableList<String>, var punct: String, val text: String)

    private class Flat(var p: String, val word: Int)

    /** Phonemes for [text], words separated by one space, , . ; : ! ? kept after their word. */
    fun phonemize(text: String): String {
        val words = mutableListOf<Word>()
        for (token in tokens(text)) {
            if (token.length == 1 && token[0] in ",.;:!?") {
                words.lastOrNull()?.let { it.punct += token }
                continue
            }
            words += Word(wordPhones(token).toMutableList(), "", token)
        }
        // One-consonant prepositions are said as part of the next word.
        val merged = mutableListOf<Word>()
        var k = 0
        while (k < words.size) {
            val cur = words[k]
            val clitic = CLITICS[cur.text]
            if (clitic != null && cur.punct.isEmpty() && k + 1 < words.size) {
                val next = words[k + 1]
                merged += Word((listOf(clitic) + next.phones).toMutableList(), next.punct, cur.text + next.text)
                k += 2
                continue
            }
            merged += if (clitic != null) Word(mutableListOf(if (cur.text == "v") "u" else cur.text, "ə"), cur.punct, cur.text) else cur
            k++
        }
        val flat = merged.flatMapIndexed { wi, w -> w.phones.map { Flat(it, wi) } }
        allophones(flat)
        assimilate(flat, merged)
        val out = StringBuilder()
        var current = -1
        for (f in flat) {
            if (f.word != current) {
                if (current >= 0) out.append(merged[current].punct).append(' ')
                current = f.word
            }
            out.append(f.p)
        }
        if (current >= 0) out.append(merged[current].punct)
        return nasals(out.toString())
    }

    /**
     * Words (lower case, in the letters the rules know) and the pause marks `, . ; : ! ?`; anything else (quotes, dashes,
     * digits, spaces) only separates. A Latin letter with a diacritic is folded to its nearest Slovenian sound
     * (é -> e, ü -> u, ñ -> nj); a word with a letter of another script is skipped whole, never cut.
     */
    private fun tokens(text: String): List<String> {
        val out = mutableListOf<String>()
        val word = StringBuilder()
        var skip = false
        fun end() {
            if (word.isNotEmpty() && !skip) out += word.toString()
            word.clear()
            skip = false
        }
        for (c in text) {
            when {
                c.isLetter() -> {
                    val lower = c.lowercaseChar()
                    val folded = if (lower in KNOWN_LETTERS) lower.toString() else FOLDED[lower]
                    if (folded == null) skip = true else word.append(folded)
                }
                c.category == CharCategory.NON_SPACING_MARK -> {} // a combining accent: the base letter alone is spoken
                c in ",.;:!?" -> { end(); out += c.toString() }
                else -> end()
            }
        }
        end()
        return out
    }

    private fun nasals(s: String): String {
        val b = StringBuilder(s)
        for (i in 0 until b.length - 1) if (b[i] == 'n' && (b[i + 1] == 'k' || b[i + 1] == 'ɡ')) b[i] = 'ŋ'
        return b.toString()
    }

    private fun segments(w: String): List<Seg> {
        val s = mutableListOf<Seg>()
        var i = 0
        fun at(k: Int) = if (i + k < w.length) w[i + k] else ' '
        fun palatal(letter: Char, ipa: String): Boolean {
            if (w[i] != letter || at(1) != 'j') return false
            val after = at(2)
            if (after == ' ' || after == 'i' || after !in VOWEL_LETTERS) {
                s += Seg(ipa, 'C')
            } else {
                s += Seg(letter.toString(), 'C'); s += Seg("j", 'C')
            }
            i += 2
            return true
        }
        while (i < w.length) {
            val c = w[i]
            if (palatal('l', "ʎ") || palatal('n', "ɲ")) continue
            if (c == 'd' && at(1) == 'ž') { s += Seg("dʒ", 'C'); i += 2; continue }
            when {
                c in VOWEL_LETTERS -> s += Seg(c.toString(), 'V')
                c == 'č' || c == 'ć' -> s += Seg("tʃ", 'C')
                c == 'š' -> s += Seg("ʃ", 'C')
                c == 'ž' -> s += Seg("ʒ", 'C')
                c == 'đ' -> s += Seg("dʒ", 'C')
                c == 'c' -> s += Seg("ts", 'C')
                c == 'h' -> s += Seg(if (i > 0 && (w[i - 1] == 'i' || (at(1) != ' ' && at(1) !in VOWEL_LETTERS))) "h" else "x", 'C')
                c == 'g' -> s += Seg("ɡ", 'C')
                c == 'r' -> s += Seg("r", 'R')
                c == 'v' || c == 'w' -> s += Seg("ʋ", 'C')
                c == 'q' -> s += Seg("k", 'C')
                c == 'x' -> { s += Seg("k", 'C'); s += Seg("s", 'C') }
                c == 'y' -> s += Seg("j", 'C')
                c.isLetter() -> s += Seg(c.toString(), 'C')
            }
            i++
        }
        // An r with no vowel on either side is a syllable of its own.
        val out = mutableListOf<Seg>()
        for ((k, seg) in s.withIndex()) {
            if (seg.kind == 'R') {
                val before = k > 0 && s[k - 1].kind == 'V'
                val after = k + 1 < s.size && s[k + 1].kind == 'V'
                if (!before && !after) out += Seg("ə", 'V')
                out += Seg("r", 'C')
            } else {
                out += seg
            }
        }
        return out
    }

    /** Index into [segs] of the stressed nucleus and its mark, or null for an unstressed word. */
    private fun stress(w: String, nuclei: List<Int>): Pair<Int, String>? {
        if (nuclei.isEmpty() || w in UNSTRESSED) return null
        if (w in SECONDARY) return nuclei[0] to "ˌ"
        return when {
            w in SHORT_E || nuclei.size == 1 -> nuclei[0]
            (w.endsWith("il") || w.endsWith("al") || w.endsWith("ol")) -> nuclei.last()
            w.endsWith("el") && nuclei.size >= 3 -> nuclei.last()
            w.endsWith("aj") && nuclei.size == 2 -> nuclei.last()
            else -> nuclei[nuclei.size - 2]
        } to "ˈ"
    }

    private fun wordPhones(w: String): List<String> {
        FIXED[w]?.let { return it.map { c -> c.toString() } }
        val segs = segments(w)
        val nuclei = segs.indices.filter { segs[it].kind == 'V' }
        val (si, mark) = stress(w, nuclei) ?: (-1 to "")
        val out = mutableListOf<String>()
        for ((k, seg) in segs.withIndex()) {
            if (seg.kind != 'V') { out += seg.p; continue }
            val pre = if (k == si) mark else ""
            val long = k == si && mark == "ˈ"
            out += when {
                seg.p == "ə" -> pre + "ə"
                seg.p == "e" || seg.p == "o" -> when {
                    long && w in SHORT_E -> pre + "ɛ"
                    long && w.endsWith("el") && nuclei.size == 1 -> pre + "ə"
                    long -> pre + seg.p + "ː"
                    seg.p == "e" && k == nuclei.last() && k + 2 == segs.size && segs.last().p in listOf("n", "r") && w != "ter" -> pre + "ə"
                    else -> pre + (if (seg.p == "e") "ɛ" else "ɔ")
                }
                else -> pre + seg.p + if (long) "ː" else ""
            }
        }
        return out
    }

    private fun base(p: String) = p.replace("ˈ", "").replace("ˌ", "").replace("ː", "")

    private fun isVowel(p: String) = base(p) in VOWEL_PHONES

    /** v and l: ʋ / l before a vowel, otherwise w (u at the start of a phrase-initial v + consonant). */
    private fun allophones(flat: List<Flat>) {
        for (i in flat.indices) {
            val f = flat[i]
            val next = flat.getOrNull(i + 1)
            val sameNext = next != null && next.word == f.word
            val nb = if (next != null) base(next.p) else ""
            if (f.p == "ʋ") {
                val afterVowel = i > 0 && flat[i - 1].word == f.word && isVowel(flat[i - 1].p)
                when {
                    sameNext && (isVowel(next.p) || nb == "j" || nb == "ʋ") -> {}
                    sameNext && nb == "r" && afterVowel -> {}
                    sameNext -> f.p = if (afterVowel) "w" else "u"
                    else -> f.p = "w"
                }
            }
            if (f.p == "l" && !(sameNext && (isVowel(next.p) || nb == "j"))) f.p = "w"
        }
    }

    /** Obstruents take the voicing of the next obstruent (across words) and devoice before a pause or at a word end. */
    private fun assimilate(flat: List<Flat>, words: List<Word>) {
        for (i in flat.indices.reversed()) {
            val f = flat[i]
            val b = base(f.p)
            if (b !in OBSTRUENTS) continue
            val next = flat.getOrNull(i + 1)
            val sameNext = next != null && next.word == f.word
            val pause = next == null || (!sameNext && words[f.word].punct.isNotEmpty())
            val trigger = if (pause || next == null) null else base(next.p)
            val voicedNext: Boolean? = when {
                trigger == null -> false
                trigger in OBSTRUENTS -> trigger in VOICED_TO_VOICELESS
                else -> null
            }
            when (voicedNext) {
                null -> if (!sameNext && b in VOICED_TO_VOICELESS) f.p = f.p.replace(b, VOICED_TO_VOICELESS.getValue(b))
                true -> if (b in VOICELESS_TO_VOICED && b != "f") f.p = f.p.replace(b, VOICELESS_TO_VOICED.getValue(b))
                false -> if (b in VOICED_TO_VOICELESS) f.p = f.p.replace(b, VOICED_TO_VOICELESS.getValue(b))
            }
        }
    }

    companion object {
        private const val KNOWN_LETTERS = "abcdefghijklmnopqrstuvwxyzčšžćđ"
        private val FOLDED: Map<Char, String> = buildMap {
            fun fold(to: String, letters: String) = letters.forEach { put(it, to) }
            fold("a", "àáâãäåāăąǎ"); fold("e", "èéêëēĕėęěæ"); fold("i", "ìíîïīĭįıǐýÿ"); fold("o", "òóôõöøōŏőǒœ")
            fold("u", "ùúûüūŭůűųǔ"); fold("c", "çĉċ"); fold("n", "ńņň"); fold("nj", "ñ"); fold("s", "śŝşș")
            fold("z", "źż"); fold("r", "ŕŗř"); fold("l", "ĺļľł"); fold("t", "ţťț"); fold("d", "ďð")
            fold("g", "ĝğġģ"); fold("h", "ĥħ"); fold("j", "ĵ"); fold("k", "ķ"); fold("ss", "ß")
        }
        private const val VOWEL_LETTERS = "aeiou"
        private val VOWEL_PHONES = setOf("a", "e", "i", "o", "u", "ɛ", "ɔ", "ə")
        private val UNSTRESSED = setOf("je", "sem", "so", "za", "bil", "če", "si", "smo", "bom", "a", "ter", "o", "sva", "sta", "ste")
        private val SECONDARY = setOf("bila", "bili", "skozi")
        private val SHORT_E = setOf("še", "le", "ker")
        private val FIXED = mapOf("sem" to "səm", "bom" to "bom", "ter" to "tɛr")
        private val CLITICS = mapOf("v" to "ʋ", "z" to "z", "s" to "s", "k" to "k")
        private val VOICED_TO_VOICELESS = mapOf("b" to "p", "d" to "t", "ɡ" to "k", "z" to "s", "ʒ" to "ʃ", "dʒ" to "tʃ", "dʑ" to "ts")
        private val VOICELESS_TO_VOICED = VOICED_TO_VOICELESS.entries.associate { (v, u) -> u to v }
        private val OBSTRUENTS = VOICED_TO_VOICELESS.keys + VOICELESS_TO_VOICED.keys + setOf("f", "x", "ɣ")
    }
}
