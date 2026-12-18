package com.retro99.saved.ui.dictionary

import com.retro99.base.ui.lookup.LookupApp
import com.retro99.base.ui.lookup.LookupChoice
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LookupSettingsTest {
    private val preferences = InMemoryPreferences()
    private val settings = LookupSettings(preferences)

    @Test fun `a fresh install uses Parrot's dictionary and offers Translate`() {
        assertEquals(LookupChoice.Parrot, settings.choice)
        assertTrue(settings.translateEnabled)
        assertFalse(settings.translateNoticeAccepted)
        assertNull(settings.webTranslator)
    }

    @Test fun `the lookup choice is remembered`() {
        settings.choice = LookupChoice.Target("process:com.livio/.Define")
        assertEquals(LookupChoice.Target("process:com.livio/.Define"), LookupSettings(preferences).choice)
        settings.choice = LookupChoice.Ask
        assertEquals(LookupChoice.Ask, LookupSettings(preferences).choice)
    }

    @Test fun `an unreadable stored choice reads as Parrot's dictionary`() {
        preferences.putString(PreferencesKey.LookupChoice, "from-a-newer-version")
        assertEquals(LookupChoice.Parrot, settings.choice)
    }

    @Test fun `Translate can be turned off and the notice remembered`() {
        settings.translateEnabled = false
        settings.translateNoticeAccepted = true
        val again = LookupSettings(preferences)
        assertFalse(again.translateEnabled)
        assertTrue(again.translateNoticeAccepted)
    }

    @Test fun `the web translator is remembered and can be cleared`() {
        settings.webTranslator = "deepl"
        assertEquals("deepl", LookupSettings(preferences).webTranslator)
        settings.webTranslator = null
        assertNull(settings.webTranslator)
    }

    private val parrot = LookupOption("parrot", "Parrot")
    private val ask = LookupOption("ask", "Ask")
    private val apps = listOf(LookupApp("process:a/b", "A"), LookupApp("define:c/d", "C"))

    @Test fun `the sheet lists Parrot then ask then every app`() {
        assertEquals(listOf("parrot", "ask", "app:process:a/b", "app:define:c/d"), lookupOptions(true, apps, parrot, ask).map { it.key })
    }

    @Test fun `a platform without asking does not list it`() {
        assertEquals(listOf("parrot", "app:process:a/b", "app:define:c/d"), lookupOptions(false, apps, parrot, ask).map { it.key })
    }

    @Test fun `a stored app that is gone shows as Parrot's dictionary`() {
        val options = lookupOptions(true, apps, parrot, ask)
        assertEquals("app:process:a/b", shownLookupKey(LookupChoice.Target("process:a/b"), options))
        assertEquals("parrot", shownLookupKey(LookupChoice.Target("process:gone/x"), options))
        assertEquals("ask", shownLookupKey(LookupChoice.Ask, options))
    }

    @Test fun `an app row takes its action as title and the app as subtitle`() {
        val row = lookupOptions(false, listOf(LookupApp("process:a/b", "ChatGPT · Ask ChatGPT", app = "ChatGPT", action = "Ask ChatGPT")), parrot, ask).last()
        assertEquals("Ask ChatGPT", row.label)
        assertEquals("ChatGPT", row.help)
        assertEquals("ChatGPT · Ask ChatGPT", row.summary)
    }
}
