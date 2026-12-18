/*
 * Ported from misaki (https://github.com/hexgrad/misaki, misaki/en.py at commit
 * fba1236595f2d2bf21d414ba6e57d25256afada3: apply_stress, stress_weight, Lexicon.get_NNP,
 * get_special_case, get_parent_tag, is_known, lookup, _s, stem_s, _ed, stem_ed, _ing,
 * stem_ing, get_word).
 * Copyright hexgrad. Licensed under the Apache License, Version 2.0; see
 * lib/g2p/licenses/misaki-LICENSE. Changes: rewritten in Kotlin; reads the Kokoro pack's
 * flattened lexicon plus misaki's gold extras instead of misaki's JSON; spaCy's
 * part-of-speech tags are replaced by the caller's guess (KokoroG2p.guessTag).
 */
package com.retro99.g2p

internal const val PRIMARY = 'ˈ'
internal const val SECONDARY = 'ˌ'
internal const val VOWELS = "AIOQWYaiuæɑɒɔəɛɜɪʊʌᵻ"
internal const val CONSONANTS = "bdfhjklmnpstvwzðŋɡɹɾʃʒʤʧθ"
private const val DIPHTHONGS = "AIOQWYʤʧ"
private const val US_TAUS = "AIOWYiuæɑəɛɪɹʊʌ"
private val SYMBOLS = mapOf("%" to "percent", "&" to "and", "+" to "plus", "@" to "at")

internal fun stressWeight(ps: String): Int = ps.sumOf { if (it in DIPHTHONGS) 2 else 1 }

internal fun applyStress(ps: String, stress: Double?): String {
    if (stress == null) return ps
    val hasPrimary = PRIMARY in ps
    val hasSecondary = SECONDARY in ps
    return when {
        stress < -1 -> ps.replace(PRIMARY.toString(), "").replace(SECONDARY.toString(), "")
        stress == -1.0 || ((stress == 0.0 || stress == -0.5) && hasPrimary) ->
            ps.replace(SECONDARY.toString(), "").replace(PRIMARY, SECONDARY)
        (stress == 0.0 || stress == 0.5 || stress == 1.0) && !hasPrimary && !hasSecondary ->
            if (ps.none { it in VOWELS }) ps else restress(SECONDARY + ps)
        stress >= 1 && !hasPrimary && hasSecondary -> ps.replace(SECONDARY, PRIMARY)
        stress > 1 && !hasPrimary && !hasSecondary ->
            if (ps.none { it in VOWELS }) ps else restress(PRIMARY + ps)
        else -> ps
    }
}

/** Moves each stress mark to just before the next vowel. */
private fun restress(ps: String): String = ps.mapIndexed { i, c ->
    val position = if (c == PRIMARY || c == SECONDARY) {
        (i until ps.length).firstOrNull { ps[it] in VOWELS }?.let { it - 0.5 } ?: i.toDouble()
    } else {
        i.toDouble()
    }
    position to c
}.sortedWith(compareBy({ it.first }, { it.second })).joinToString("") { it.second.toString() }

/** What misaki's token context carries from the words to the right. */
internal class Ctx(val futureVowel: Boolean?, val futureTo: Boolean)

/**
 * One accent's dictionaries: the pack lexicon (lowercase word -> phonemes) and misaki's gold
 * extras (case-sensitive word -> tag -> phonemes, "" = spell the letters).
 */
internal class MisakiLexicon(
    private val words: Map<String, String>,
    private val extras: Map<String, Map<String, String>>,
    val british: Boolean,
) {
    /** A dictionary entry: misaki's golds/silvers with grow_dictionary's case variants. */
    private fun entry(word: String): Any? {
        extras[word]?.let { return it }
        if (word == word.lowercase()) return words[word]
        val lower = word.lowercase()
        if (word == lower.replaceFirstChar { it.uppercaseChar() }) return extras[lower] ?: words[lower]
        return null
    }

    fun contains(word: String) = entry(word) != null

    private fun letter(c: Char): String? = if (c == 'a' || c == 'A') "ˈA" else words[c.lowercaseChar().toString()]

    fun nnp(word: String): String? {
        val letters = word.filter { it.isLetter() }.map { letter(it) ?: return null }
        if (letters.isEmpty()) return null
        val ps = applyStress(letters.joinToString(""), 0.0)
        val last = ps.lastIndexOf(SECONDARY)
        return if (last < 0) ps else ps.substring(0, last) + PRIMARY + ps.substring(last + 1)
    }

    private fun specialCase(word: String, tag: String?, stress: Double?, ctx: Ctx?): String? = when {
        word in SYMBOLS -> lookup(SYMBOLS.getValue(word), null, null, ctx)
        '.' in word.trim('.') && word.replace(".", "").let { it.isNotEmpty() && it.all(Char::isLetter) } &&
            word.split('.').maxOf { it.length } < 3 -> nnp(word)
        word == "a" || word == "A" -> "ɐ"
        word == "am" || word == "Am" || word == "AM" ->
            if (ctx?.futureVowel == null || word != "am" || (stress != null && stress > 0)) gold("am") else "ɐm"
        word == "an" || word == "An" || word == "AN" -> "ɐn"
        word == "I" -> "${SECONDARY}I"
        word == "to" || word == "To" || word == "TO" -> when (ctx?.futureVowel) {
            null -> gold("to")
            false -> "tə"
            true -> "tʊ"
        }
        word == "in" || word == "In" || word == "IN" -> if (ctx?.futureVowel == null) "${PRIMARY}ɪn" else "ɪn"
        word == "the" || word == "The" || word == "THE" -> if (ctx?.futureVowel == true) "ði" else "ðə"
        word.lowercase() == "vs" -> lookup("versus", null, null, ctx)
        word == "used" || word == "Used" || word == "USED" ->
            (extras["used"]?.get(if ((tag == "VBD" || tag == "JJ") && ctx?.futureTo == true) "VBD" else "DEFAULT"))
        else -> null
    }

    private fun gold(word: String): String? = when (val e = entry(word)) {
        is String -> e
        is Map<*, *> -> e["DEFAULT"] as String?
        else -> null
    }

    private fun parentTag(tag: String?): String? = when {
        tag == null -> null
        tag.startsWith("VB") -> "VERB"
        tag.startsWith("NN") -> "NOUN"
        tag.startsWith("ADV") || tag.startsWith("RB") -> "ADV"
        tag.startsWith("ADJ") || tag.startsWith("JJ") -> "ADJ"
        else -> tag
    }

    private fun isKnown(word: String): Boolean {
        if (contains(word) || word in SYMBOLS) return true
        if (word.isEmpty() || !word.all { it in 'a'..'z' || it in 'A'..'Z' }) return false
        if (word.length == 1) return true
        if (word == word.uppercase() && contains(word.lowercase())) return true
        return word.substring(1) == word.substring(1).uppercase()
    }

    fun lookup(word: String, tag: String?, stress: Double?, ctx: Ctx?): String? {
        var w = word
        var isNnp = false
        if (w == w.uppercase() && entry(w) == null) {
            w = w.lowercase()
            isNnp = tag == "NNP"
        }
        var ps: Any? = entry(w)
        if (ps is Map<*, *>) {
            var t = tag
            if (ctx != null && ctx.futureVowel == null && "None" in ps) {
                t = "None"
            } else if (t !in ps) {
                t = parentTag(t)
            }
            ps = (ps[t] ?: ps["DEFAULT"]) as String?
            if (ps == "") ps = null
        }
        if (ps == null || (isNnp && PRIMARY !in (ps as String))) {
            nnp(w)?.let { return it }
        }
        return (ps as String?)?.let { applyStress(it, stress) }
    }

    private fun suffixS(stem: String?): String? = when {
        stem.isNullOrEmpty() -> null
        stem.last() in "ptkfθ" -> stem + "s"
        stem.last() in "szʃʒʧʤ" -> stem + (if (british) "ɪ" else "ᵻ") + "z"
        else -> stem + "z"
    }

    /** misaki's -s ending on a phoneme string (plural numbers, currency units). */
    fun plural(ps: String): String? = suffixS(ps)

    private fun stemS(word: String, tag: String?, stress: Double?, ctx: Ctx?): String? {
        if (word.length < 3 || !word.endsWith("s")) return null
        val stem = when {
            !word.endsWith("ss") && isKnown(word.dropLast(1)) -> word.dropLast(1)
            (word.endsWith("'s") || (word.length > 4 && word.endsWith("es") && !word.endsWith("ies"))) &&
                isKnown(word.dropLast(2)) -> word.dropLast(2)
            word.length > 4 && word.endsWith("ies") && isKnown(word.dropLast(3) + "y") -> word.dropLast(3) + "y"
            else -> return null
        }
        return suffixS(lookup(stem, tag, stress, ctx))
    }

    private fun suffixEd(stem: String?): String? = when {
        stem.isNullOrEmpty() -> null
        stem.last() in "pkfθʃsʧ" -> stem + "t"
        stem.last() == 'd' -> stem + (if (british) "ɪ" else "ᵻ") + "d"
        stem.last() != 't' -> stem + "d"
        british || stem.length < 2 -> stem + "ɪd"
        stem[stem.length - 2] in US_TAUS -> stem.dropLast(1) + "ɾᵻd"
        else -> stem + "ᵻd"
    }

    private fun stemEd(word: String, tag: String?, stress: Double?, ctx: Ctx?): String? {
        if (word.length < 4 || !word.endsWith("d")) return null
        val stem = when {
            !word.endsWith("dd") && isKnown(word.dropLast(1)) -> word.dropLast(1)
            word.length > 4 && word.endsWith("ed") && !word.endsWith("eed") && isKnown(word.dropLast(2)) -> word.dropLast(2)
            else -> return null
        }
        return suffixEd(lookup(stem, tag, stress, ctx))
    }

    private fun suffixIng(stem: String?): String? = when {
        stem.isNullOrEmpty() -> null
        british -> if (stem.last() in "əː") null else stem + "ɪŋ"
        stem.length > 1 && stem.last() == 't' && stem[stem.length - 2] in US_TAUS -> stem.dropLast(1) + "ɾɪŋ"
        else -> stem + "ɪŋ"
    }

    private val doubled = Regex("([bcdgklmnprstvxz])\\1ing$|cking$")

    private fun stemIng(word: String, tag: String?, stress: Double?, ctx: Ctx?): String? {
        if (word.length < 5 || !word.endsWith("ing")) return null
        val stem = when {
            word.length > 5 && isKnown(word.dropLast(3)) -> word.dropLast(3)
            isKnown(word.dropLast(3) + "e") -> word.dropLast(3) + "e"
            word.length > 5 && doubled.containsMatchIn(word) && isKnown(word.dropLast(4)) -> word.dropLast(4)
            else -> return null
        }
        return suffixIng(lookup(stem, tag, stress, ctx))
    }

    /** misaki's Lexicon.get_word: dictionary, special cases, then the suffix rules. */
    fun getWord(word: String, tag: String?, stress: Double?, ctx: Ctx?): Pair<String, Source>? {
        specialCase(word, tag, stress, ctx)?.let { return it to Source.LEXICON }
        var w = word
        val wl = word.lowercase()
        if (w.length > 1 && w.replace("'", "").all(Char::isLetter) && w != wl &&
            (tag != "NNP" || w.length > 7) && !contains(w) &&
            (w == w.uppercase() || w.substring(1) == w.substring(1).lowercase()) &&
            (contains(wl) || stemS(wl, tag, stress, ctx) != null || stemEd(wl, tag, stress, ctx) != null ||
                stemIng(wl, tag, stress, ctx) != null)
        ) {
            w = wl
        }
        if (isKnown(w)) return lookup(w, tag, stress, ctx)?.let { it to Source.LEXICON }
        if (w.endsWith("s'") && isKnown(w.dropLast(2) + "'s")) {
            return lookup(w.dropLast(2) + "'s", tag, stress, ctx)?.let { it to Source.LEXICON }
        }
        if (w.endsWith("'") && isKnown(w.dropLast(1))) return lookup(w.dropLast(1), tag, stress, ctx)?.let { it to Source.LEXICON }
        val ruled = stemS(w, tag, stress, ctx) ?: stemEd(w, tag, stress, ctx) ?: stemIng(w, tag, stress ?: 0.5, ctx)
        return ruled?.let { it to Source.RULES }
    }
}
