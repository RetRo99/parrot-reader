package com.retro99.auth.domain.usecase

import com.retro99.database.api.DatabaseCleaner
import com.retro99.preferences.api.PositionChoiceKeys
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogoutClearsPositionChoicesTest {
    private val cleaner = object : DatabaseCleaner { override suspend fun clearAllData() {} }

    private fun prefs() = InMemoryPreferences().also {
        PositionChoiceKeys.put(it, "abs", "b1", "x")
        PositionChoiceKeys.put(it, "other", "b2", "y")
    }

    @Test
    fun `signing out of all servers clears every remembered choice`() = runTest {
        val preferences = prefs()
        LogoutUseCase(LogoutRegistry(emptyList()), cleaner, preferences).logoutAll()
        assertNull(preferences.getStringOrNull(PreferencesKey.PositionChoice("abs", "b1")))
        assertNull(preferences.getStringOrNull(PreferencesKey.PositionChoice("other", "b2")))
        assertNull(preferences.getStringOrNull(PreferencesKey.PositionChoiceIndex))
    }

    @Test
    fun `signing out of one server clears only its choices`() = runTest {
        val preferences = prefs()
        LogoutUseCase(LogoutRegistry(emptyList()), cleaner, preferences)("abs")
        assertNull(preferences.getStringOrNull(PreferencesKey.PositionChoice("abs", "b1")))
        assertEquals("y", preferences.getStringOrNull(PreferencesKey.PositionChoice("other", "b2")))
    }
}
