package com.retro99.saved.ui.dictionary

import com.retro99.base.ui.translate.LanguageMode
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Single

/** Language mode, kept on this device: which books use it, and the language sentences are translated into. */
@Single
class LanguageModeSettings(private val preferences: Preferences) {
    fun mode(bookUuid: String): LanguageMode =
        LanguageMode.parse(preferences.getStringOrNull(PreferencesKey.BookLanguageMode(bookUuid)))

    fun observeMode(bookUuid: String): Flow<LanguageMode> =
        preferences.observeStringOrNull(PreferencesKey.BookLanguageMode(bookUuid)).map(LanguageMode::parse)

    fun setMode(bookUuid: String, mode: LanguageMode) {
        val key = PreferencesKey.BookLanguageMode(bookUuid)
        if (mode == LanguageMode.Off) preferences.remove(key) else preferences.putString(key, mode.key)
    }

    /**
     * [observeMode] of a book that can open as several copies: the key of the [opened] copy, else the first present key
     * among [copyIds] (given library copy first, then by id). Reads only; never writes or deletes.
     */
    fun observeMode(opened: String, copyIds: Collection<String>): Flow<LanguageMode> =
        combine((listOf(opened) + copyIds).distinct().map { preferences.observeStringOrNull(key(it)) }) { kept -> LanguageMode.parse(kept.firstOrNull { it != null }) }

    /** [setMode] of a book that can open as several copies: the same value under every copy, Off as the value "off" (an absent key would let another copy's value show). */
    fun setMode(opened: String, mode: LanguageMode, copyIds: Collection<String>) =
        (listOf(opened) + copyIds).distinct().forEach { preferences.putString(key(it), mode.key) }

    private fun key(id: String) = PreferencesKey.BookLanguageMode(id)

    /** The person's pick, as a base tag; null until they choose. */
    var target: String?
        get() = preferences.getStringOrNull(PreferencesKey.LanguageTarget)?.baseTag()
        set(value) = if (value == null) preferences.remove(PreferencesKey.LanguageTarget) else preferences.putString(PreferencesKey.LanguageTarget, value.baseTag())

    /** The language to translate into: the pick, or [appLanguage] (a tag such as "de-AT") before one is made. */
    fun target(appLanguage: String): String = target ?: appLanguage.baseTag()

    fun observeTarget(): Flow<String?> = preferences.observeStringOrNull(PreferencesKey.LanguageTarget).map { it?.baseTag() }

    /** The language a book is translated into: the pick of the [opened] copy, else of the first of [copyIds], else [target] (QA-BUG-0564). */
    fun target(appLanguage: String, opened: String, copyIds: Collection<String>): String =
        (listOf(opened) + copyIds).distinct().firstNotNullOfOrNull { preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(it)) }?.baseTag()
            ?: target(appLanguage)

    fun observeTarget(opened: String, copyIds: Collection<String>): Flow<String?> =
        combine(listOf(preferences.observeStringOrNull(PreferencesKey.LanguageTarget)) + (listOf(opened) + copyIds).distinct().map { preferences.observeStringOrNull(PreferencesKey.BookLanguageTarget(it)) }) { values ->
            (values.drop(1).firstOrNull { it != null } ?: values.first())?.baseTag()
        }

    /** The book's pick, kept under every copy; it is also the default for books with no pick of their own. */
    fun setTarget(tag: String, opened: String, copyIds: Collection<String>) {
        (listOf(opened) + copyIds).distinct().forEach { preferences.putString(PreferencesKey.BookLanguageTarget(it), tag.baseTag()) }
        target = tag
    }

    private fun String.baseTag() = substringBefore('-').lowercase()
}
