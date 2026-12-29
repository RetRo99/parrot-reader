package com.retro99.saved.ui.selection

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.decodeStoredObject
import com.retro99.preferences.api.encodeStoredObject
import com.retro99.preferences.api.putStringsOrRestore
import com.retro99.preferences.api.withSelectionMenuShortcutsLock
import com.retro99.reader.domain.cast.CAST_MODE
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.core.annotation.Single

/** IDs are stored on every platform and exchanged with Parrot Cloud. */
enum class SelectionShortcut(val id: String) {
    Highlight("highlight"),
    Copy("copy"),
    LookUp("lookup"),
    Listen("listen"),
    Note("note"),
    Search("search"),
    Share("share"),
    QuoteCard("quote"),
    Translate("translate"),
    TranslateSentence("translate-sentence"),
    ThisIs("this-is"),
    Ask("ask"),
    FixPronunciation("fix-pronunciation"),
    SaveWord("word"),
}

internal val SelectionShortcut.availableInBuild: Boolean
    get() = this != SelectionShortcut.ThisIs || CAST_MODE

enum class SelectionOpening(val id: String) {
    Menu("menu"), LookUp("lookup"), Translate("translate"), Note("note"), SaveWord("word"),
}

enum class SelectionMenuPreview(val id: String) {
    None("none"), Definition("definition"), Translation("translation"),
}

internal data class SelectionMenuCapabilities(
    val inlineTranslation: Boolean = true,
    val listen: Boolean = true,
    val manualTranslation: Boolean = true,
) {
    fun offers(shortcut: SelectionShortcut, translationPreview: Boolean = false): Boolean = shortcut.availableInBuild && when (shortcut) {
        SelectionShortcut.Listen -> listen
        SelectionShortcut.Translate -> manualTranslation || translationPreview
        SelectionShortcut.TranslateSentence -> inlineTranslation
        else -> true
    }
}

data class SelectionMenuConfig(
    val shortcuts: List<SelectionShortcut> = listOf(
        SelectionShortcut.Highlight, SelectionShortcut.Copy, SelectionShortcut.LookUp, SelectionShortcut.Listen,
    ),
    val opening: SelectionOpening = SelectionOpening.Menu,
    val preview: SelectionMenuPreview = SelectionMenuPreview.None,
    /** Whether the expanded menu shows the "Who is this?" X-Ray strip. */
    val xray: Boolean = true,
) {
    val activePreview: SelectionMenuPreview
        get() = if (opening == SelectionOpening.Menu) preview else SelectionMenuPreview.None

    fun openingWithInlineTranslation(available: Boolean): SelectionOpening =
        if (opening == SelectionOpening.Translate && !available) SelectionOpening.Menu else opening

    fun previewWithInlineTranslation(available: Boolean): SelectionMenuPreview =
        if (activePreview == SelectionMenuPreview.Translation && !available) SelectionMenuPreview.None else activePreview

    companion object {
        const val MAX_SHORTCUTS = 4
    }
}

private fun List<SelectionShortcut>.normalized() = distinct().take(SelectionMenuConfig.MAX_SHORTCUTS)

private const val XRAY_OFF = "off"

private fun decodeMenu(shortcuts: String?, opening: String?, preview: String?, xray: String?): SelectionMenuConfig {
    val defaults = SelectionMenuConfig()
    val stored = decodeStoredObject<List<String>>(shortcuts)
    val row = when {
        stored == null -> defaults.shortcuts
        stored.isEmpty() -> emptyList() // The person put every action in More.
        else -> stored.mapNotNull { id -> SelectionShortcut.entries.find { it.id == id } }
            .normalized().ifEmpty { defaults.shortcuts }
    }
    return SelectionMenuConfig(
        shortcuts = row,
        opening = SelectionOpening.entries.find { it.id == opening } ?: defaults.opening,
        preview = SelectionMenuPreview.entries.find { it.id == preview } ?: defaults.preview,
        xray = xray != XRAY_OFF,
    )
}

@Single
class SelectionMenuSettings(private val preferences: Preferences) {
    val current: SelectionMenuConfig
        get() = decodeMenu(
            preferences.getStringOrNull(PreferencesKey.SelectionMenuShortcuts),
            preferences.getStringOrNull(PreferencesKey.SelectionMenuOpening),
            preferences.getStringOrNull(PreferencesKey.SelectionMenuPreview),
            preferences.getStringOrNull(PreferencesKey.SelectionMenuXRay),
        )

    fun observe(): Flow<SelectionMenuConfig> = combine(
        preferences.observeStringOrNull(PreferencesKey.SelectionMenuShortcuts),
        preferences.observeStringOrNull(PreferencesKey.SelectionMenuOpening),
        preferences.observeStringOrNull(PreferencesKey.SelectionMenuPreview),
        preferences.observeStringOrNull(PreferencesKey.SelectionMenuXRay),
        ::decodeMenu,
    ).distinctUntilChanged()

    /** Write only the fields changed by this action so other devices' changes to the remaining fields survive. */
    fun save(original: SelectionMenuConfig, edited: SelectionMenuConfig): SelectionMenuConfig = withSelectionMenuShortcutsLock {
        val shortcuts = edited.shortcuts.normalized()
        val latest = current.shortcuts
        val added = (shortcuts - original.shortcuts.toSet()).singleOrNull()
        val removed = (original.shortcuts - shortcuts.toSet()).singleOrNull()
        val isSlotSwap = added != null && removed != null &&
            original.shortcuts.map { if (it == removed) added else it } == shortcuts
        val updated = if (isSlotSwap && added != null) {
            // A cloud pull can add the action while the local editor is still choosing a slot.
            if (added in latest) latest else latest.map { if (it == removed) added else it }
        } else shortcuts
        preferences.putStringsOrRestore(buildMap {
            if (original.shortcuts != shortcuts && latest != updated) {
                put(PreferencesKey.SelectionMenuShortcuts, encodeStoredObject(updated.map { it.id }))
            }
            if (original.opening != edited.opening) put(PreferencesKey.SelectionMenuOpening, edited.opening.id)
            if (original.preview != edited.preview) put(PreferencesKey.SelectionMenuPreview, edited.preview.id)
            if (original.xray != edited.xray) put(PreferencesKey.SelectionMenuXRay, if (edited.xray) "on" else XRAY_OFF)
        })
        current
    }
}
