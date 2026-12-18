package com.retro99.preferences.implementation

import com.retro99.preferences.api.PreferencesKey
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.ObservableSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class MultiplatformPreferencesDurableTest {
    private class RecordingSettings(val written: MutableList<String> = mutableListOf()) :
        ObservableSettings by MapSettings(), DurableSettings {
        override fun putStringDurably(key: String, value: String) { written += "$key=$value" }
    }

    @Test
    fun `a durable put goes through the settings' own durable write`() {
        val settings = RecordingSettings()

        MultiplatformPreferences(settings).putStringDurably(PreferencesKey.PendingBookSettingsMoves, "a")

        assertEquals(listOf("PendingBookSettingsMoves=a"), settings.written)
    }

    @Test
    fun `a durable put on settings without one is a plain put`() {
        val settings = MapSettings()

        MultiplatformPreferences(settings).putStringDurably(PreferencesKey.PendingBookSettingsMoves, "a")

        assertEquals("a", settings.getStringOrNull("PendingBookSettingsMoves"))
    }
}
