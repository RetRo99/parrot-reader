package com.retro99.analytics.implementation

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UsageDataSharingTest {
    private val preferences = InMemoryPreferences()
    private val applied = mutableListOf<Boolean>()

    private fun manager(isDebug: Boolean = false) =
        UsageDataSharingManager(preferences, { isDebug }) { applied += it }.also { it.initialize() }

    @Test
    fun noAnswerMeansOn() {
        val sharing = manager()
        assertEquals(listOf(true), applied)
        assertTrue(sharing.enabled.value)
    }

    @Test
    fun theDefaultIsSavedAtTheFirstStart() {
        manager()
        assertEquals("true", preferences.getStringOrNull(PreferencesKey.UsageDataSharing))
    }

    @Test
    fun theSavedDefaultIsNotAnAnswerButTheSwitchIsOne() {
        val sharing = manager()
        assertFalse(preferences.getBoolean(PreferencesKey.UsageDataSharingAnswered))
        sharing.setEnabled(true)
        assertTrue(preferences.getBoolean(PreferencesKey.UsageDataSharingAnswered))
    }

    @Test
    fun aSavedOffIsKept() {
        manager().setEnabled(false)
        applied.clear()
        val again = manager()
        assertEquals(listOf(false), applied)
        assertFalse(again.enabled.value)
    }

    @Test
    fun debugBuildsNeverSendWhateverTheSwitchSays() {
        val sharing = manager(isDebug = true)
        sharing.setEnabled(true)
        assertEquals(listOf(false, false), applied)
        assertTrue(sharing.enabled.value)
    }

    @Test
    fun theSwitchTurnsCollectionOnAndOffAtOnce() {
        val sharing = manager()
        sharing.setEnabled(false)
        sharing.setEnabled(true)
        assertEquals(listOf(true, false, true), applied)
    }

    @Test
    fun turningOnSetsBothSdksAndKeepsReports() {
        val calls = mutableListOf<String>()
        applyFirebaseCollection(true, { calls += "fa $it" }, { calls += "crash $it" }) { calls += "delete" }
        assertEquals(listOf("fa true", "crash true"), calls)
    }

    @Test
    fun turningOffSetsBothSdksAndDeletesUnsentReports() {
        val calls = mutableListOf<String>()
        applyFirebaseCollection(false, { calls += "fa $it" }, { calls += "crash $it" }) { calls += "delete" }
        assertEquals(listOf("fa false", "crash false", "delete"), calls)
    }
}
