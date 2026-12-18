package com.retro99.reader.domain.pronunciation

import kotlinx.serialization.Serializable

/** [word] as written in the book, [sounds] as it should be said ("Hermione" to "her-MY-oh-nee"). */
@Serializable
data class PronunciationRule(val word: String, val sounds: String)

/** How far a rule reaches. Book is the narrowest and wins over Series, which wins over All. */
enum class PronunciationScope { Book, Series, All }

data class ScopedPronunciationRule(val rule: PronunciationRule, val scope: PronunciationScope)

private data class Hit(val start: Int, val end: Int, val sounds: String)

/**
 * [text] with each rule's word replaced by how it should sound, for the voice only. Whole words, any case,
 * a trailing 's kept ("Hermione's"); never inside a longer word ("Don" is not found in "Don't" or "Donut").
 * Rules are found in one pass over the original text: where two overlap, the one that starts first wins, then
 * the longer one, and a respelling is never rewritten by another rule.
 */
fun applyPronunciations(text: String, rules: List<PronunciationRule>): String {
    val usable = rules.filter { rule -> rule.word.isNotBlank() }
    if (usable.isEmpty() || text.isEmpty()) return text
    val hits = mutableListOf<Hit>()
    for (rule in usable) {
        val word = rule.word.trim()
        var from = 0
        while (true) {
            val at = text.indexOf(word, from, ignoreCase = true)
            if (at < 0) break
            if (isWholeWord(text, at, at + word.length)) hits += Hit(at, at + word.length, rule.sounds)
            from = at + 1
        }
    }
    if (hits.isEmpty()) return text
    // sortedWith is stable: of two equal places the earlier rule in the list wins.
    val ordered = hits.sortedWith(compareBy<Hit> { it.start }.thenByDescending { it.end })
    val out = StringBuilder()
    var cursor = 0
    for (hit in ordered) {
        if (hit.start < cursor) continue
        out.append(text, cursor, hit.start).append(hit.sounds)
        cursor = hit.end
    }
    return out.append(text, cursor, text.length).toString()
}

private fun Char?.isWordChar() = this != null && isLetterOrDigit()

private fun isApostrophe(c: Char?) = c == '\'' || c == '’'

private fun isWholeWord(text: String, start: Int, end: Int): Boolean {
    val before = text.getOrNull(start - 1)
    if (before.isWordChar()) return false
    // O'Hara: the Hara is not the word Hara.
    if (isApostrophe(before) && text.getOrNull(start - 2).isWordChar()) return false
    val after = text.getOrNull(end)
    if (after.isWordChar()) return false
    if (isApostrophe(after) && text.getOrNull(end + 1).isWordChar()) {
        // Only the possessive 's belongs to the word; Don't and Hermione'll are other words.
        val possessive = text.getOrNull(end + 1).let { it == 's' || it == 'S' } && !text.getOrNull(end + 2).isWordChar()
        if (!possessive) return false
    }
    return true
}
