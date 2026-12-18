package com.retro99.reader.domain.pronunciation

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The pronunciation fixes: per book, per series (by series name, the key the Library groups by) and for all books.
 * Kept in this device's preferences, so no database change; they do not sync (no per-book reader setting does).
 */
@Single
class PronunciationLexicon(@Provided private val preferences: Preferences) {

    /**
     * An immutable snapshot, replaced whole: the engine, the queue and the sheet read it from different threads.
     * A lost update only costs one more parse.
     */
    @kotlin.concurrent.Volatile
    private var memo: Map<String, Pair<List<String?>, List<ScopedPronunciationRule>>> = emptyMap()

    /**
     * Remembers the book's series, so a series rule reaches it from the queue and the engine without the reader.
     * An empty list is an answer too ("no series"), kept apart from "not asked yet".
     */
    fun rememberSeries(bookUuid: String, seriesKeys: List<String>) {
        val key = PreferencesKey.PronunciationSeries(bookUuid)
        val value = seriesKeys.distinct().ifEmpty { listOf(NO_SERIES) }.joinToString("\n")
        if (preferences.getStringOrNull(key) == value) return
        preferences.putString(key, value)
    }

    /**
     * Learns the book's series from [resolve] (the library) once, so a book that was never opened still gets its
     * series' fixes when its chapters are prepared. [resolve] returns null when the library cannot say, which is
     * asked again next time.
     */
    suspend fun ensureSeries(bookUuid: String, resolve: suspend () -> List<String>?) {
        if (preferences.getStringOrNull(PreferencesKey.PronunciationSeries(bookUuid)) != null) return
        resolve()?.let { keys -> rememberSeries(bookUuid, keys) }
    }

    private fun seriesKeys(bookUuid: String): List<String> =
        preferences.getStringOrNull(PreferencesKey.PronunciationSeries(bookUuid)).orEmpty().lines()
            .filter { it.isNotBlank() && it != NO_SERIES }

    /** Whether the book belongs to a series, so the series switch can be offered. */
    fun hasSeries(bookUuid: String): Boolean = seriesKeys(bookUuid).isNotEmpty()

    private fun load(scopeKey: String): List<PronunciationRule> =
        preferences.getObject<List<PronunciationRule>>(PreferencesKey.PronunciationRules(scopeKey)).orEmpty()

    private fun scopeKeys(bookUuid: String, scope: PronunciationScope): List<String> = when (scope) {
        PronunciationScope.Book -> listOf("book:$bookUuid")
        PronunciationScope.Series -> seriesKeys(bookUuid)
        PronunciationScope.All -> listOf("all")
    }

    /** Every rule that reaches the book, one per word: the book's own over its series' over everyone's. */
    fun rulesFor(bookUuid: String): List<ScopedPronunciationRule> {
        val raw = listOf(PronunciationScope.Book, PronunciationScope.Series, PronunciationScope.All).flatMap { scope ->
            scopeKeys(bookUuid, scope).map { key -> preferences.getStringOrNull(PreferencesKey.PronunciationRules(key)) }
        }
        memo[bookUuid]?.takeIf { it.first == raw }?.let { return it.second }
        val seen = mutableSetOf<String>()
        val merged = listOf(PronunciationScope.Book, PronunciationScope.Series, PronunciationScope.All).flatMap { scope ->
            scopeKeys(bookUuid, scope).flatMap(::load).map { rule -> ScopedPronunciationRule(rule, scope) }
        }.filter { seen.add(it.rule.word.trim().lowercase()) }
        memo = memo + (bookUuid to (raw to merged))
        return merged
    }

    /** [text] as the voice should be given it. The text on screen is never changed. */
    fun spoken(bookUuid: String, text: String): String {
        val rules = rulesFor(bookUuid)
        return if (rules.isEmpty()) text else applyPronunciations(text, rules.map { it.rule })
    }

    /** Adds the rule, or replaces the one for the same word at that scope. A word has one rule per scope. */
    fun save(bookUuid: String, rule: PronunciationRule, scope: PronunciationScope) {
        val clean = PronunciationRule(rule.word.trim(), rule.sounds.trim())
        if (clean.word.isEmpty() || clean.sounds.isEmpty()) return
        scopeKeys(bookUuid, scope).forEach { key ->
            val others = load(key).filterNot { it.word.trim().equals(clean.word, ignoreCase = true) }
            preferences.putObject(PreferencesKey.PronunciationRules(key), others + clean)
        }
    }

    /**
     * Edits [old] into [rule] at [scope]. The old rule goes unless the edit narrows it: making an all-books fix
     * apply to this book only leaves the all-books fix for every other book and adds the narrower one.
     */
    fun replace(bookUuid: String, old: ScopedPronunciationRule, rule: PronunciationRule, scope: PronunciationScope) {
        if (scope.ordinal >= old.scope.ordinal) remove(bookUuid, old.rule.word, old.scope)
        save(bookUuid, rule, scope)
    }

    fun remove(bookUuid: String, word: String, scope: PronunciationScope) {
        scopeKeys(bookUuid, scope).forEach { key ->
            val rules = load(key)
            val kept = rules.filterNot { it.word.trim().equals(word.trim(), ignoreCase = true) }
            if (kept.size == rules.size) return@forEach
            if (kept.isEmpty()) preferences.remove(PreferencesKey.PronunciationRules(key))
            else preferences.putObject(PreferencesKey.PronunciationRules(key), kept)
        }
    }

    private companion object {
        /** Stored for a book the library says has no series. */
        const val NO_SERIES = "-"
    }
}
