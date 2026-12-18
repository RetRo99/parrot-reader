package com.retro99.g2p

private val VOWELS_US = mapOf(
    "AA" to "ɑ", "AE" to "æ", "AH" to "ʌ", "AO" to "ɔ", "AW" to "W", "AY" to "I", "EH" to "ɛ",
    "ER" to "ɜɹ", "EY" to "A", "IH" to "ɪ", "IY" to "i", "OW" to "O", "OY" to "Y", "UH" to "ʊ", "UW" to "u",
)
private val VOWELS_GB = VOWELS_US + mapOf(
    "AE" to "a", "AA" to "ɑː", "AO" to "ɔː", "ER" to "ɜː", "IY" to "iː", "UW" to "uː", "OW" to "Q",
)
private val CONSONANTS_ARPA = mapOf(
    "B" to "b", "CH" to "ʧ", "D" to "d", "DH" to "ð", "F" to "f", "G" to "ɡ", "HH" to "h", "JH" to "ʤ",
    "K" to "k", "L" to "l", "M" to "m", "N" to "n", "NG" to "ŋ", "P" to "p", "R" to "ɹ", "S" to "s",
    "SH" to "ʃ", "T" to "t", "TH" to "θ", "V" to "v", "W" to "w", "Y" to "j", "Z" to "z", "ZH" to "ʒ",
)
private const val FLAP_BEFORE = "AIOWYiuæɑəɛɪɹʊʌ"

/**
 * CMUdict / g2p_en ARPAbet (stress digits on vowels) -> misaki phonemes, the set Kokoro was
 * trained on. Stress marks go right before the vowel, as in misaki. American: intervocalic
 * T before an unstressed vowel becomes the flap ɾ. British: R only before a vowel, long
 * vowels marked ː, OW -> Q. Measured against the pack lexicon on the 48,988 words both
 * have: 63.7 % exact (US), 44.0 % (GB); most misses are reduced vowels (ə / ɪ / ᵻ).
 * Returns null for a phone it does not know.
 */
internal fun arpabetToMisaki(phones: List<String>, british: Boolean): String? {
    val vowels = if (british) VOWELS_GB else VOWELS_US
    class Phone(val text: String, val vowel: Boolean, val stress: Char?)
    val mapped = phones.mapIndexed { i, arpa ->
        val base = arpa.trimEnd('0', '1', '2')
        val stress = arpa.getOrNull(base.length)
        val vowel = vowels[base]
        when {
            vowel == null -> Phone(CONSONANTS_ARPA[base] ?: return null, false, null)
            base == "AH" && stress == '0' -> {
                // Syllabic l, as misaki writes it: "squabbles" skwˈɑbᵊlz.
                val syllabicL = phones.getOrNull(i + 1) == "L" &&
                    phones.getOrNull(i + 2)?.last()?.isDigit() != true
                Phone(if (syllabicL) "ᵊ" else "ə", true, stress)
            }
            base == "ER" && stress == '0' -> Phone(if (british) "ə" else "əɹ", true, stress)
            base == "IY" && stress == '0' -> Phone("i", true, stress)
            base == "UW" && stress == '0' && !british -> Phone("u", true, stress)
            else -> Phone(vowel, true, stress)
        }
    }
    val out = StringBuilder()
    mapped.forEachIndexed { i, phone ->
        val next = mapped.getOrNull(i + 1)
        var text = phone.text
        if (british && text == "ɹ" && next?.vowel != true) return@forEachIndexed
        if (!british && text == "t" && i > 0 && next != null && next.vowel && next.stress == '0' &&
            out.isNotEmpty() && out.last() in FLAP_BEFORE
        ) {
            text = "ɾ"
        }
        if (phone.stress == '1') out.append(PRIMARY)
        if (phone.stress == '2') out.append(SECONDARY)
        out.append(text)
    }
    return out.toString()
}

/**
 * CMUdict's `cmudict.dict` (https://github.com/cmusphinx/cmudict, BSD-2-Clause) -> word to
 * misaki phonemes. Keeps the first pronunciation of each word, skips `word(2)` variants
 * and `#` comments, and words [skip] says are already known.
 */
internal fun parseCmudict(text: String, british: Boolean, skip: (String) -> Boolean): Map<String, String> {
    val out = HashMap<String, String>()
    for (raw in text.lineSequence()) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) continue
        val parts = line.split(' ')
        val word = parts[0]
        if ('(' in word || word in out || skip(word)) continue
        arpabetToMisaki(parts.drop(1), british)?.let { out[word] = it }
    }
    return out
}
