package com.retro99.dictionary

import com.retro99.base.bookLanguageCode
import kotlinx.serialization.Serializable

@Serializable
data class DictionarySense(val gloss: String, val example: String? = null, val language: String = "en")
@Serializable
data class DictionaryGroup(val partOfSpeech: String, val senses: List<DictionarySense>)
@Serializable
data class DictionaryEntry(val headword: String, val ipa: String? = null, val groups: List<DictionaryGroup>) {
    val firstSense: DictionarySense get() = groups.first().senses.first()
    val partOfSpeech: String get() = groups.first().partOfSpeech
    val copyText: String get() = "$headword — ${firstSense.gloss}"
}

sealed interface DefinitionState {
    data class Found(val entry: DictionaryEntry) : DefinitionState
    data class NotFound(val word: String) : DefinitionState
    data class Pack(val state: DictionaryPackState) : DefinitionState

    /** No name matched in a book whose ordinary vocabulary is outside the English dictionary. */
    data object EnglishOnly : DefinitionState
}

private val selectionWhitespace = Regex("\\s+")

/** An exact name may span several words or a line break in the reader. */
fun dictionaryWord(selection: String): String? {
    val word = selection.replace("\u00ad", "").replace('‑', '-').replace('‐', '-').trim()
        .trim { !it.isLetterOrDigit() && !it.isDictionaryMark() && it != '\'' && it != '’' }
        .trim('\'', '’').replace('’', '\'').replace(selectionWhitespace, " ")
    return word.takeIf { it.length in 1..100 && it.any(Char::isLetter) &&
        it.all { char -> char.isLetterOrDigit() || char.isDictionaryMark() || char == '\'' || char == '-' || char == ' ' || char == '.' } }
}

private fun Char.isDictionaryMark(): Boolean = category in setOf(
    CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK,
)

/** Exact → supplied forms → conservative rules → hyphen parts. All reads stay on the device. */
fun lookupDictionary(word: String, exact: (String) -> DictionaryEntry?, forms: (String) -> List<String>): DictionaryEntry? {
    val key = word.lowercase()
    exact(key)?.let { return it }
    forms(key).forEach { form ->
        val entry = exact(form) ?: return@forEach
        if (form == "be") {
            // The pack shares this key with Be, the chemical symbol. Its inflections belong to the verb.
            val verbs = entry.groups.filter { it.partOfSpeech == "verb" }
            if (verbs.isNotEmpty()) return entry.copy(headword = form, groups = verbs)
        }
        return entry
    }
    val candidates = buildList {
        if (key.endsWith("'s")) add(key.dropLast(2))
        if (key.endsWith("n't")) {
            add(when (key) { "can't" -> "can"; "won't" -> "will"; "shan't" -> "shall"; else -> key.dropLast(3) })
        }
        for (suffix in listOf("ing", "ed")) if (key.endsWith(suffix) && key.length > suffix.length + 2) {
            val stem = key.dropLast(suffix.length)
            add(stem); add(stem + "e")
            if (stem.length > 2 && stem.last() == stem[stem.lastIndex - 1]) add(stem.dropLast(1))
            if (suffix == "ed" && stem.endsWith("i")) add(stem.dropLast(1) + "y")
        }
        if (key.endsWith("ies")) add(key.dropLast(3) + "y")
        if (key.endsWith("es")) add(key.dropLast(2))
        if (key.endsWith("s") && !key.endsWith("ss")) add(key.dropLast(1))
    }
    candidates.distinct().forEach { exact(it)?.let { entry -> return entry } }
    if ('-' in key) key.split('-').filter { it.isNotEmpty() }.forEach { part ->
        lookupDictionary(part, exact, forms)?.let { return it }
    }
    return null
}

/** A shared name keeps the selected spelling as its heading and labels each possible person. */
internal fun wikidataEntry(selected: String, slovene: Boolean, matches: List<PersonMatches>): DictionaryEntry? {
    val first = matches.firstOrNull() ?: return null
    val ambiguous = matches.size > 1
    val senses = matches.map { row ->
        val useSlovene = row.slovene != null && (slovene || row.english == null)
        val description = if (useSlovene) requireNotNull(row.slovene) else requireNotNull(row.english)
        val gloss = if (ambiguous || !row.name.equals(selected, ignoreCase = true)) "${row.name} — $description" else description
        DictionarySense(gloss, language = if (useSlovene) "sl" else "en")
    }
    return DictionaryEntry(if (ambiguous) selected else first.name, groups = listOf(DictionaryGroup("person", senses)))
}

/** Keep English vocabulary, WordNet names, places and people available when a spelling overlaps. */
internal fun lookupSelection(
    text: String,
    language: String?,
    word: (String) -> DictionaryEntry?,
    name: (String) -> DictionaryEntry?,
    places: (String, String) -> DictionaryEntry?,
    people: (String, Boolean) -> DictionaryEntry?,
): DictionaryEntry? {
    val code = bookLanguageCode(language)
    val english = code == null || code == "en"
    val slovene = code == "sl"

    fun lookup(selected: String): DictionaryEntry? {
        val capitalized = selected.any(Char::isUpperCase)
        if (!english && !capitalized && selected.any(Char::isLowerCase)) return null

        val key = selected.lowercase()
        val lexeme = if (english && ' ' !in selected) word(selected) else null
        var named = name(key)
        var place = places(key, "")
        var person = people(selected, slovene)
        if (english && named == null && place == null && person == null && key.endsWith("'s")) {
            val possessiveBase = key.dropLast(2)
            named = name(possessiveBase)
            place = places(possessiveBase, "")
            person = people(selected.dropLast(2), slovene)
        }
        if (lexeme == null && named == null && place == null && person == null) {
            // The reader trims final punctuation from dotted initials and multiword names such as D.C. and Park Ave.
            if ('.' in key || ' ' in key) name("$key.")?.let { return it }
            if (!slovene || !capitalized) return null
            // Common Slovenian locatives: Bledu → Bled, Ljubljani → Ljubljana. Only accept indexed Slovenian places.
            val nominative = when {
                key.endsWith('u') -> key.dropLast(1)
                key.endsWith('i') -> key.dropLast(1) + "a"
                else -> return null
            }
            return places(nominative, "SI")
        }
        val entries = when {
            !capitalized -> listOfNotNull(lexeme, named, place, person)
            lexeme?.headword.equals(selected, ignoreCase = true) -> listOfNotNull(named, lexeme, place, person)
            else -> listOfNotNull(named, place, person, lexeme)
        }
        val first = entries.first()
        return if (entries.size == 1) first else first.copy(groups = entries.flatMap { it.groups })
    }

    lookup(text)?.let { return it }
    if (slovene && ' ' in text && text.substringBefore(' ').lowercase() in listOf("v", "na")) {
        return lookup(text.substringAfter(' '))
    }
    return null
}
