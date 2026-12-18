package com.retro99.server.implementation.source

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InstallationDeviceIdentityTest {
    @Test
    fun `installation UUID is generated once and persisted in preferences`() {
        val preferences = InMemoryPreferences()
        val provider = InstallationDeviceIdentityImpl(preferences)

        val first = provider.getOrCreate()
        val second = provider.getOrCreate()

        assertTrue(first.id.matches(UUID_PATTERN.toRegex()))
        assertEquals(first.id, second.id)
        assertEquals(first.id, preferences.getStringOrNull(PreferencesKey.InstallationDeviceId))
        assertEquals(first.name, second.name)
    }

    private companion object {
        const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    }
}
