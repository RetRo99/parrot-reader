package com.retro99.analytics.implementation

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebUsageDataSharingTest {
    private val preferences = InMemoryPreferences()
    private val sdk = RecordingPostHogSdk()

    private fun sharing(isDebug: Boolean = false) =
        WebUsageDataSharing(preferences, isDebug, PostHogClient("phc_test", "web", { sdk })).also { it.initialize() }

    @Test
    fun aReleaseCollectsWithoutAQuestion() {
        val sharing = sharing()
        assertTrue(sharing.isAvailable)
        assertTrue(sharing.enabled.value)
        assertEquals(listOf("setup phc_test", "register platform=web"), sdk.calls)
    }

    @Test
    fun theSwitchIsAnAnswerThatCanSyncAndStartingIsNot() {
        val sharing = sharing()
        assertFalse(preferences.getBoolean(PreferencesKey.UsageDataSharingAnswered))
        sharing.setEnabled(true)
        assertTrue(preferences.getBoolean(PreferencesKey.UsageDataSharingAnswered))
    }

    @Test
    fun turningItOffIsSavedAndOptsOut() {
        val sharing = sharing()
        sharing.setEnabled(false)
        assertFalse(sharing.enabled.value)
        assertEquals("false", preferences.getStringOrNull(PreferencesKey.UsageDataSharing))
        assertEquals("optOut", sdk.calls.last())
    }

    @Test
    fun aSavedOffStaysOffAtTheNextStart() {
        preferences.putString(PreferencesKey.UsageDataSharing, "false")
        val sharing = sharing()
        assertFalse(sharing.enabled.value)
        assertEquals(emptyList(), sdk.calls)
    }

    @Test
    fun aDevBuildNeverCollects() {
        val sharing = sharing(isDebug = true)
        sharing.setEnabled(true)
        assertTrue(sharing.enabled.value)
        assertEquals(emptyList(), sdk.calls)
    }
}
