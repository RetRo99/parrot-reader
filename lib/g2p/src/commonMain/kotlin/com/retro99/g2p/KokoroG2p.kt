package com.retro99.g2p

import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import okio.Path

/** Where a word's phonemes came from. */
enum class Source { LEXICON, RULES, CMUDICT, MODEL, NONE }

/**
 * Kokoro v1.0's English front end without espeak-ng: text -> misaki phonemes, the symbols
 * Kokoro was trained on (docs/ios-read-aloud-plan.md section 3.8). Each word goes, in order,
 * to the pack lexicon with misaki's special cases and its suffix and possessive rules
 * ([MisakiLexicon]), then CMUdict, then the g2p_en model ([G2pEnModel]). Numbers,
 * abbreviations, Roman numerals and accents are spelled out first ([TextNormalizer]).
 *
 * Differences from misaki: no spaCy, so part-of-speech readings come from a guess on the
 * word before ([guessTag]); Roman numerals are read as numbers (misaki spells the letters).
 * Feed [phonemize]'s result to [KokoroTokens.ids].
 */
class KokoroG2p(
    lexicon: String,
    extras: String,
    cmudict: String?,
    private val model: G2pEnModel?,
    val british: Boolean,
) {
    private val lex: MisakiLexicon
    private val cmu: Cmudict?

    init {
        val words = HashMap<String, String>(400_000)
        for (line in lexicon.lineSequence()) {
            val space = line.indexOf(' ')
            if (space <= 0) continue
            val word = line.substring(0, space)
            if (word !in words) words[word] = line.substring(space + 1).replace(" ", "")
        }
        val extraMap = HashMap<String, HashMap<String, String>>()
        for (line in extras.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size == 3) extraMap.getOrPut(parts[0]) { HashMap() }[parts[1]] = parts[2]
        }
        lex = MisakiLexicon(words, extraMap, british)
        cmu = cmudict?.let { text -> Cmudict(text, british) { it in words } }
    }

    private enum class Kind { WORD, NUMBER, PUNCT }

    private class Token(val text: String, val kind: Kind) {
        var space = false
        var currency: Char? = null
        var spoken: List<String>? = null
        var phonemes: String? = null
    }

    /**
     * Phonemes for [text], words separated by spaces and punctuation kept, as misaki writes
     * them for Kokoro v1.0 (flap ɾ as T). [onWord] hears every word and number with the
     * source that read it; a word nothing could read ([Source.NONE], only without a
     * model) is left out.
     */
    fun phonemize(text: String, onWord: ((String, Source) -> Unit)? = null): String {
        val tokens = expand(tokenize(capsGuard(text)))
        var ctx = Ctx(null, false)
        for (i in tokens.indices.reversed()) {
            val token = tokens[i]
            val previous = tokens.getOrNull(i - 1)?.takeIf { it.kind == Kind.WORD }?.text
            val read = when (token.kind) {
                Kind.PUNCT -> token.text to Source.LEXICON
                Kind.NUMBER -> number(token)
                Kind.WORD -> token.spoken?.let { spoken(it, ctx) } ?: word(token.text, guessTag(token.text, previous), ctx)
            }
            token.phonemes = read?.first
            if (token.kind != Kind.PUNCT) onWord?.invoke(token.text, read?.second ?: Source.NONE)
            ctx = tokenContext(ctx, token)
        }
        val out = StringBuilder()
        for (token in tokens) {
            val ps = token.phonemes.orEmpty()
            out.append(ps)
            if (token.space && ps.isNotEmpty()) out.append(' ')
        }
        val result = out.toString().replace(Regex(" {2,}"), " ").trim()
        return if (british) result else result.replace('ɾ', 'T').replace('ʔ', 't')
    }

    // --- words ---

    private fun word(text: String, tag: String?, ctx: Ctx): Pair<String, Source>? {
        val stress = if (text == text.lowercase()) null else if (text == text.uppercase()) 2.0 else 0.5
        lex.getWord(text, tag, stress, ctx)?.let { return it }
        val plain = TextNormalizer.stripAccents(text)
        if (plain != text) lex.getWord(plain, tag, stress, ctx)?.let { return it }
        val lower = plain.lowercase()
        cmuWord(lower)?.let { return applyStress(it, stress) to Source.CMUDICT }
        if ('-' in plain) {
            val parts = plain.split('-').filter { it.isNotEmpty() }
            val read = parts.map { part -> word(part, null, ctx) ?: return modelWord(lower) }
            return joinCompound(parts, read.map { it.first }) to read.maxOf { it.second }
        }
        return modelWord(lower)
    }

    private fun cmuWord(lower: String): String? {
        val dictionary = cmu ?: return null
        dictionary[lower]?.let { return it }
        val stem = when {
            lower.endsWith("'s") -> lower.dropLast(2)
            lower.endsWith("s'") -> lower.dropLast(2) + "s"
            lower.endsWith("'") -> return dictionary[lower.dropLast(1)]
            else -> return null
        }
        if (lower.endsWith("s'")) return dictionary[stem]
        return dictionary[stem]?.let { lex.plural(it) }
    }

    private fun modelWord(lower: String): Pair<String, Source>? {
        val letters = lower.filter { it in 'a'..'z' }
        if (model == null || letters.isEmpty()) return null
        return arpabetToMisaki(model.predict(letters), british)?.let { it to Source.MODEL }
    }

    /** misaki's G2P.resolve_tokens for a hyphenated word: keep at most half the primary stresses. */
    private fun joinCompound(parts: List<String>, phonemes: List<String>): String {
        val ps = phonemes.toMutableList()
        val indices = ps.indices.filter { ps[it].isNotEmpty() }
            .map { Triple(PRIMARY in ps[it], stressWeight(ps[it]), it) }
        if (indices.size == 2 && parts[indices[0].third].length == 1) {
            ps[indices[1].third] = applyStress(ps[indices[1].third], -0.5)
        } else if (indices.size >= 2 && indices.count { it.first } > (indices.size + 1) / 2) {
            indices.sortedWith(compareBy({ it.first }, { it.second }, { it.third }))
                .take(indices.size / 2)
                .forEach { ps[it.third] = applyStress(ps[it.third], -0.5) }
        }
        return ps.joinToString("")
    }

    /** Words a Roman numeral or an abbreviation stands for, read with the running context. */
    private fun spoken(words: List<String>, ctx: Ctx): Pair<String, Source>? {
        var local = ctx
        val out = ArrayList<String>()
        for (w in words.reversed()) {
            val ps = word(w, null, local)?.first ?: return null
            out.add(0, ps)
            local = Ctx(firstSound(ps) ?: local.futureVowel, w == "to")
        }
        return out.joinToString(" ") to Source.LEXICON
    }

    private fun number(token: Token): Pair<String, Source>? {
        val words = TextNormalizer.number(token.text, token.currency) ?: return null
        val out = words.map { w ->
            val ps = lex.lookup(w.word, null, w.stress, null) ?: return null
            if (w.plural) lex.plural(ps) ?: ps else ps
        }
        return out.joinToString(" ") to Source.LEXICON
    }

    // --- context ---

    private fun firstSound(ps: String): Boolean? {
        for (c in ps) {
            if (c in NON_QUOTE_PUNCTS) return null
            if (c in VOWELS) return true
            if (c in CONSONANTS) return false
        }
        return null
    }

    private fun tokenContext(ctx: Ctx, token: Token): Ctx {
        val ps = token.phonemes
        var vowel = ctx.futureVowel
        if (!ps.isNullOrEmpty()) {
            val first = ps.firstOrNull { it in VOWELS || it in CONSONANTS || it in NON_QUOTE_PUNCTS }
            if (first != null) vowel = if (first in NON_QUOTE_PUNCTS) null else first in VOWELS
        }
        val futureTo = token.text == "to" || token.text == "To" || token.text == "TO"
        return Ctx(vowel, futureTo)
    }

    /**
     * Stand-in for spaCy's part-of-speech tag, from the word before. Only words with more
     * than one reading (read, live, close, record, used...) care.
     */
    private fun guessTag(word: String, previous: String?): String? {
        val prev = previous?.lowercase()
        return when {
            word.length > 1 && word.any(Char::isLetter) && word.none(Char::isLowerCase) -> "NNP"
            word.lowercase() == "used" -> if (prev in BE_FORMS) "VBN" else "VBD"
            prev in HAVE_FORMS -> "VBN"
            prev == "he" || prev == "she" || prev == "it" -> "VBD" // "he read": present would be "reads"
            prev in VERB_CUES -> "VB"
            prev in DETERMINERS -> "NN"
            else -> null
        }
    }

    // --- tokens ---

    /** Text that is mostly capitals (headings) is read as ordinary words, not letters. */
    private fun capsGuard(text: String): String {
        val words = text.split(' ', '\n', '\t').map { w -> w.filter(Char::isLetter) }.filter { it.length > 1 }
        val caps = words.count { w -> w.none(Char::isLowerCase) }
        return if (words.size >= 3 && caps * 2 > words.size) text.lowercase().replace(Regex("\\bi\\b"), "I") else text
    }

    private fun tokenize(text: String): List<Token> {
        val tokens = ArrayList<Token>()
        val t = text.replace('’', '\'').replace('‘', '\'').replace("--", "—")
        // Phone numbers, ISBNs, dates: hyphens there separate numbers, they are no range.
        val groupHyphens = DIGIT_GROUPS.findAll(t).flatMap { m -> m.range.filter { t[it] == '-' || t[it] == '–' } }.toSet()
        var i = 0
        fun add(token: Token) = tokens.add(token)
        while (i < t.length) {
            val c = t[i]
            val next = t.getOrNull(i + 1)
            val clock = if (c.isDigit()) clockTime(t, i) else null
            when {
                c.isWhitespace() -> {
                    tokens.lastOrNull()?.space = true
                    i++
                }
                c.isLetter() -> {
                    val start = i
                    if (next == '.' && t.getOrNull(i + 2)?.isLetter() == true && t.getOrNull(i + 3) == '.') {
                        while (i + 1 < t.length && t[i].isLetter() && t[i + 1] == '.') i += 2 // e.g. U.S.
                    } else {
                        while (i < t.length && (t[i].isLetter() ||
                                ((t[i] == '\'' || t[i] == '-') && t.getOrNull(i + 1)?.isLetter() == true && i > start))
                        ) {
                            i++
                        }
                        if (t.getOrNull(i) == '\'' && t[i - 1] == 's') i++ // sisters'
                    }
                    add(Token(t.substring(start, i), Kind.WORD))
                }
                clock != null -> {
                    val (written, words) = clock
                    add(Token(written, Kind.WORD).also { it.spoken = words })
                    i += written.length
                }
                c.isDigit() || (c in TextNormalizer.currencySymbols && next?.isDigit() == true) -> {
                    val currency = c.takeIf { !it.isDigit() }
                    if (currency != null) i++
                    val start = i
                    while (i < t.length && (t[i].isDigit() || (t[i] in ",." && t.getOrNull(i + 1)?.isDigit() == true))) i++
                    val suffix = Regex("^(st|nd|rd|th|'s|s)(?![A-Za-z])").find(t.substring(i, minOf(t.length, i + 4)))?.value
                    if (suffix != null) i += suffix.length
                    add(Token(t.substring(start, i), Kind.NUMBER).also { it.currency = currency })
                }
                c == '"' -> {
                    val opening = i == 0 || t[i - 1].isWhitespace() || t[i - 1] in "(—“"
                    add(Token(if (opening) "“" else "”", Kind.PUNCT))
                    i++
                }
                c == '−' && next?.isDigit() == true -> { // U+2212 MINUS SIGN; elsewhere it is dropped
                    tokens.lastOrNull()?.space = true
                    add(Token("minus", Kind.WORD).also { it.space = true })
                    i++
                }
                c == '-' || c == '–' -> {
                    val previous = t.getOrNull(i - 1)
                    val unspaced = previous != null && !previous.isWhitespace() && next != null && !next.isWhitespace()
                    when {
                        unspaced && previous!!.isDigit() && next!!.isDigit() -> { // 1914–1918, pages 12-15
                            tokens.lastOrNull()?.space = true
                            if (i !in groupHyphens) add(Token("to", Kind.WORD).also { it.space = true })
                        }
                        // 2-year-old, B-52; an en dash between letters (Paris–London) keeps its pause
                        unspaced && previous!!.isLetterOrDigit() && next!!.isLetterOrDigit() &&
                            !(c == '–' && previous.isLetter() && next.isLetter()) ->
                            tokens.lastOrNull()?.space = true
                        c == '-' && next?.isDigit() == true && (previous == null || previous.isWhitespace() || previous in "(\"“'") ->
                            add(Token("minus", Kind.WORD).also { it.space = true })
                        else -> add(Token("—", Kind.PUNCT))
                    }
                    i++
                }
                c in PUNCTS -> {
                    add(Token(c.toString(), Kind.PUNCT))
                    i++
                }
                c.toString() in SYMBOL_WORDS -> {
                    tokens.lastOrNull()?.takeIf { it.kind == Kind.NUMBER }?.space = true // 10% -> ten percent
                    add(Token(c.toString(), Kind.WORD))
                    i++
                }
                else -> {
                    if (c in WORD_BREAK_SYMBOLS) tokens.lastOrNull()?.space = true // and/or
                    i++
                }
            }
        }
        return tokens
    }

    /** "3:45" at [at] as the written time and its words, or null when it is not a clock time. */
    private fun clockTime(t: String, at: Int): Pair<String, List<String>>? {
        val match = CLOCK_TIME.matchAt(t, at) ?: return null
        val words = TextNormalizer.time(match.groupValues[1].toInt(), match.groupValues[2].toInt()) ?: return null
        return match.value to words
    }

    /** Abbreviations ("Mr." -> mr) and Roman numerals ("Chapter IV" -> four) become words. */
    private fun expand(tokens: List<Token>): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            val dot = tokens.getOrNull(i + 1)?.takeIf { it.text == "." && !token.space }
            val key = token.text.lowercase()
            if (token.kind == Kind.WORD && dot != null && key in TextNormalizer.abbreviationKeys) {
                val after = tokens.getOrNull(i + 2)
                val word = TextNormalizer.abbreviation(token.text, after?.text)
                if (word != null) {
                    // "etc. Then": the full stop also ends the sentence.
                    val endsSentence = key in TextNormalizer.sentenceEndAbbreviations &&
                        after?.kind == Kind.WORD && after.text.first().isUpperCase()
                    out += Token(token.text, Kind.WORD).also { it.spoken = listOf(word); it.space = dot.space && !endsSentence }
                    if (endsSentence) out += dot
                    i += 2
                    continue
                }
            }
            if (token.kind == Kind.WORD) TextNormalizer.dottedWords[key]?.let { token.spoken = it }
            if (token.kind == Kind.WORD && token.spoken == null) {
                val previous = out.lastOrNull()?.takeIf { it.kind == Kind.WORD }?.text
                TextNormalizer.roman(token.text, previous)?.let { token.spoken = it }
            }
            out += token
            i++
        }
        return out
    }

    companion object {
        private const val PUNCTS = ";:,.!?—…“”()"
        internal const val NON_QUOTE_PUNCTS = ";:,.!?—…"
        private val SYMBOL_WORDS = setOf("%", "&", "+", "@")
        private const val WORD_BREAK_SYMBOLS = "/*_#~="
        private val CLOCK_TIME = Regex("(?<![\\d:])(\\d{1,2}):(\\d{2})(?![\\d:])")
        private val DIGIT_GROUPS = Regex("\\d+(?:[-–]\\d+){2,}")
        private val BE_FORMS = setOf("is", "was", "are", "were", "be", "been", "being", "am", "get", "got", "'s")
        private val HAVE_FORMS = setOf("had", "has", "have", "having", "'ve", "'d")
        private val VERB_CUES = setOf(
            "to", "will", "would", "can", "could", "shall", "should", "may", "might", "must", "do", "does", "did",
            "don't", "doesn't", "didn't", "won't", "can't", "couldn't", "wouldn't", "shouldn't", "i", "you",
            "we", "they", "please", "let's",
        )
        private val DETERMINERS = setOf(
            "a", "an", "the", "this", "that", "these", "those", "his", "her", "my", "your", "their", "our",
            "its", "some", "any", "no", "every", "each",
        )

        /**
         * Loads the front end from a directory holding lexicon-us-en.txt / lexicon-gb-en.txt
         * (the Kokoro pack), misaki-us-extra.tsv / misaki-gb-extra.tsv, cmudict.dict and
         * g2p_en.bin (tools/g2p/fetch_data.py). [withModel] false leaves the model out.
         */
        fun load(dir: Path, british: Boolean = false, withModel: Boolean = true, fs: FileSystem = systemFileSystem): KokoroG2p {
            val accent = if (british) "gb" else "us"
            fun text(name: String) = fs.read(dir / name) { readUtf8() }
            return KokoroG2p(
                lexicon = text("lexicon-$accent-en.txt"),
                extras = text("misaki-$accent-extra.tsv"),
                cmudict = text("cmudict.dict"),
                model = if (withModel) G2pEnModel(fs.read(dir / "g2p_en.bin") { readByteArray() }) else null,
                british = british,
            )
        }
    }
}
