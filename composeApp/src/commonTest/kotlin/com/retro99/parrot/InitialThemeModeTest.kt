package com.retro99.parrot

import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LOCAL_ONLY = """[{"id":"local","name":"Local Files","type":"local","baseUrl":"local:","addedAt":1}]"""

class InitialThemeModeTest {
    @Test
    fun `a fresh install follows the system theme`() {
        val prefs = InMemoryPreferences()
        // What every start writes before the first screen: the built-in Local Files server.
        prefs.putString(PreferencesKey.UserScoped("default", "RegisteredServers"), LOCAL_ONLY)
        seedThemeMode(prefs)
        assertEquals("system", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(EmberMode.Day, appEmberMode(prefs.getStringOrNull(PreferencesKey.ThemeMode), isSystemDark = false, isEinkDevice = false))
    }

    @Test
    fun `an install that never picked a theme keeps Night`() {
        val prefs = InMemoryPreferences()
        prefs.putString(PreferencesKey.UserScoped("default", "RegisteredServers"), """[{"id":"local","type":"local"},{"id":"a","type":"storyteller"}]""")
        seedThemeMode(prefs)
        assertEquals("night", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertEquals(EmberMode.Night, appEmberMode(prefs.getStringOrNull(PreferencesKey.ThemeMode), isSystemDark = false, isEinkDevice = false))
    }

    @Test
    fun `a user scoped key also counts as a used install`() {
        assertEquals(ThemeMode.Night, initialThemeMode(setOf("user_abc_CatalogueSources"), emptyList()))
    }

    @Test
    fun `a stored theme is never overwritten`() {
        val prefs = InMemoryPreferences()
        prefs.putString(PreferencesKey.ThemeMode, "day")
        seedThemeMode(prefs)
        assertEquals("day", prefs.getStringOrNull(PreferencesKey.ThemeMode))
    }

    @Test
    fun `Welcome finished with only Local Files keeps Night`() {
        val prefs = InMemoryPreferences()
        prefs.putString(PreferencesKey.UserScoped("default", "RegisteredServers"), LOCAL_ONLY)
        // SkipLoginUseCase writes this when Welcome is finished with Skip.
        prefs.putBoolean(PreferencesKey.SkippedLogin, true)
        seedThemeMode(prefs)
        assertEquals("night", prefs.getStringOrNull(PreferencesKey.ThemeMode))
    }

    @Test
    fun `a user scoped skip key counts as a used install`() {
        assertEquals(ThemeMode.Night, initialThemeMode(setOf("user_abc_SkippedLogin"), emptyList()))
    }

    @Test
    fun `brand new install with only start up keys is still System`() {
        assertEquals(ThemeMode.System, initialThemeMode(setOf("RegisteredServers", "AnalyticsFirstLaunch", "InstallationDeviceId"), listOf(LOCAL_ONLY)))
    }
}
