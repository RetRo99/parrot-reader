package com.retro99.saved.ui.selection

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.SettingsWriteException
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SelectionMenuSettingsTest {
    private val preferences = InMemoryPreferences()
    private val settings = SelectionMenuSettings(preferences)
    private val defaults = SelectionMenuConfig()

    @Test
    fun `a fresh or upgraded reader keeps its original menu without writing defaults`() {
        assertEquals(
            listOf(SelectionShortcut.Highlight, SelectionShortcut.Copy, SelectionShortcut.LookUp, SelectionShortcut.Listen),
            settings.current.shortcuts,
        )
        assertEquals(SelectionOpening.Menu, settings.current.opening)
        assertEquals(SelectionMenuPreview.None, settings.current.preview)
        settings.save(defaults, defaults)
        assertEquals(emptySet(), preferences.keyNames())
    }

    @Test
    fun `the X-Ray strip is shown by default and hiding it is saved and restored`() {
        assertEquals(true, settings.current.xray)
        settings.save(defaults, defaults.copy(xray = false))
        assertEquals("off", preferences.getStringOrNull(PreferencesKey.SelectionMenuXRay))
        assertEquals(false, SelectionMenuSettings(preferences).current.xray)
        settings.save(settings.current, defaults)
        assertEquals(true, SelectionMenuSettings(preferences).current.xray)
    }

    @Test
    fun `saving and reopening preserves an explicitly empty row and both opening choices`() {
        val edited = SelectionMenuConfig(emptyList(), SelectionOpening.LookUp, SelectionMenuPreview.Translation)
        settings.save(defaults, edited)
        assertEquals("[]", preferences.getStringOrNull(PreferencesKey.SelectionMenuShortcuts))
        assertEquals(edited, SelectionMenuSettings(preferences).current)
        settings.save(edited, defaults)
        assertEquals(defaults, SelectionMenuSettings(preferences).current)
    }

    @Test
    fun `the first four distinct known shortcuts keep their stored order`() {
        preferences.putString(
            PreferencesKey.SelectionMenuShortcuts,
            """["word","future-action","word","share","copy","translate","lookup"]""",
        )
        assertEquals(
            listOf(SelectionShortcut.SaveWord, SelectionShortcut.Share, SelectionShortcut.Copy, SelectionShortcut.Translate),
            settings.current.shortcuts,
        )
        val overfull = listOf(SelectionShortcut.Share, SelectionShortcut.Share) + SelectionShortcut.entries
        settings.save(settings.current, defaults.copy(shortcuts = overfull))
        assertEquals("""["share","highlight","copy","lookup"]""", preferences.getStringOrNull(PreferencesKey.SelectionMenuShortcuts))
    }

    @Test
    fun `unreadable and newer menu values fall back without overwriting the account`() {
        preferences.putString(PreferencesKey.SelectionMenuOpening, "future-opening")
        preferences.putString(PreferencesKey.SelectionMenuPreview, "future-preview")
        listOf("broken", """{"v":2}""", """["future-action"]""").forEach { raw ->
            preferences.putString(PreferencesKey.SelectionMenuShortcuts, raw)
            assertEquals(defaults, settings.current)
            settings.save(settings.current, defaults)
            assertEquals(raw, preferences.getStringOrNull(PreferencesKey.SelectionMenuShortcuts))
            assertEquals("future-opening", preferences.getStringOrNull(PreferencesKey.SelectionMenuOpening))
            assertEquals("future-preview", preferences.getStringOrNull(PreferencesKey.SelectionMenuPreview))
        }
    }

    @Test
    fun `successive edits keep fields received from another device`() {
        val original = settings.current
        preferences.putString(PreferencesKey.SelectionMenuPreview, "definition")
        preferences.putString(PreferencesKey.SelectionMenuShortcuts, """["future-action","copy"]""")
        val updated = settings.save(original, original.copy(opening = SelectionOpening.Note))
        assertEquals(SelectionMenuConfig(listOf(SelectionShortcut.Copy), SelectionOpening.Note, SelectionMenuPreview.Definition), updated)
        assertEquals(updated.copy(preview = SelectionMenuPreview.Translation),
            settings.save(updated, updated.copy(preview = SelectionMenuPreview.Translation)))
        assertEquals("""["future-action","copy"]""", preferences.getStringOrNull(PreferencesKey.SelectionMenuShortcuts))
    }

    @Test
    fun `a stale shortcut swap keeps a newly pinned target and its other slots`() {
        val incoming = defaults.copy(shortcuts = defaults.shortcuts.dropLast(1) + SelectionShortcut.Share)
        settings.save(defaults, incoming)
        val staleSwap = defaults.copy(shortcuts = defaults.shortcuts.map {
            if (it == SelectionShortcut.Copy) SelectionShortcut.Share else it
        })

        assertEquals(incoming, settings.save(defaults, staleSwap))
        assertEquals(incoming, settings.current)
    }

    @Test
    fun `restoring a customized row puts the default shortcuts back in default order`() {
        val customized = defaults.copy(shortcuts = listOf(
            SelectionShortcut.Copy, SelectionShortcut.LookUp, SelectionShortcut.Share, SelectionShortcut.Highlight,
        ))
        preferences.putString(PreferencesKey.SelectionMenuShortcuts, """["copy","lookup","share","highlight"]""")
        assertEquals(customized, settings.current)

        assertEquals(defaults, settings.save(customized, defaults))
    }

    @Test
    fun `an open reader observes a restored setting`() = runTest {
        val observed = settings.observe().take(2).onEach {
            if (it == defaults) preferences.putString(PreferencesKey.SelectionMenuPreview, "translation")
        }.toList()
        assertEquals(listOf(defaults, defaults.copy(preview = SelectionMenuPreview.Translation)), observed)
    }

    @Test
    fun `the original draft can be retried if storage refused one of the fields`() {
        val draft = SelectionMenuConfig(emptyList(), SelectionOpening.Translate, SelectionMenuPreview.Definition)
        preferences.failWritesTo = PreferencesKey.SelectionMenuOpening.name
        assertFailsWith<SettingsWriteException> { settings.save(defaults, draft) }
        preferences.failWritesTo = null
        settings.save(defaults, draft)
        assertEquals(draft, SelectionMenuSettings(preferences).current)
    }

    @Test
    fun `cancel and an amended retry keep the original shortcuts after a later field refuses a save`() {
        val original = settings.current
        val draft = original.copy(shortcuts = listOf(SelectionShortcut.Share), preview = SelectionMenuPreview.Definition)
        preferences.failWritesTo = PreferencesKey.SelectionMenuPreview.name
        assertFailsWith<SettingsWriteException> { settings.save(original, draft) }
        assertNull(preferences.getStringOrNull(PreferencesKey.SelectionMenuShortcuts))
        assertEquals(original, SelectionMenuSettings(preferences).current)

        preferences.failWritesTo = null
        val amended = original.copy(preview = SelectionMenuPreview.Translation)
        settings.save(original, amended)
        assertEquals(amended, settings.current)
    }

    @Test
    fun `rolling back a refused draft keeps cloud updates that arrived while it was saving`() {
        val row = PreferencesKey.SelectionMenuShortcuts
        val pulled = """["share","new-action"]"""
        val racingStore = object : Preferences by preferences {
            override fun putString(key: PreferencesKey, value: String) {
                if (key == PreferencesKey.SelectionMenuPreview) {
                    preferences.putString(row, pulled)
                    throw SettingsWriteException("preview storage full")
                }
                preferences.putString(key, value)
            }
        }
        val original = settings.current
        val draft = original.copy(shortcuts = listOf(SelectionShortcut.Copy), preview = SelectionMenuPreview.Definition)
        assertFailsWith<SettingsWriteException> { SelectionMenuSettings(racingStore).save(original, draft) }
        assertEquals(pulled, preferences.getStringOrNull(row))
    }
}
