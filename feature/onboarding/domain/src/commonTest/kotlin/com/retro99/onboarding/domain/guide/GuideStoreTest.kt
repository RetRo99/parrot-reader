package com.retro99.onboarding.domain.guide

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuideStoreTest {
    private val prefs = InMemoryPreferences()
    private val store = GuideStore(prefs)

    @Test
    fun nothingStoredReadsAsTipsOnAndNothingSeen() {
        assertEquals(GuideState(), store.load())
        assertFalse(store.exists())
    }

    @Test
    fun stateRoundTripsThroughTheOneKey() {
        val state = GuideState(false, mapOf("rd-toc" to Seen.Shown, "lib-open" to Seen.DidIt), mapOf("controls" to 3))
        store.save(state)
        assertEquals(state, GuideStore(prefs).load())
        assertTrue(prefs.keyNames().contains("FirstTimeGuide"))
    }

    @Test
    fun brokenOrUnknownValuesFallBackFieldByField() {
        prefs.putString(PreferencesKey.FirstTimeGuide, """{"tipsOn":"x","seen":{"nope":"shown","rd-toc":"weird","lib-add":"dismissed"},"n":{"a":-1,"b":2}}""")
        assertEquals(GuideState(true, mapOf("lib-add" to Seen.Dismissed), mapOf("b" to 2)), store.load())
        prefs.putString(PreferencesKey.FirstTimeGuide, "not json")
        assertEquals(GuideState(), store.load())
    }

    @Test
    fun brandNewInstallStartsEmpty() {
        assertTrue(store.initOnce(installLooksUsed = false))
        assertEquals(GuideState(), store.load())
        assertTrue(store.exists())
    }

    @Test
    fun upgradedInstallStartsWithEveryTipSeen() {
        assertTrue(store.initOnce(installLooksUsed = true))
        assertEquals(GuideRegistry.ids, store.load().seen.keys)
        assertEquals(Seen.DidIt, store.load().seen["rd-zones"])
        assertTrue(store.load().tipsOn)
    }

    @Test
    fun theUpgradeCheckRunsOnlyOnce() {
        store.initOnce(installLooksUsed = false)
        assertFalse(store.initOnce(installLooksUsed = true))
        assertEquals(emptyMap(), store.load().seen)
    }
}
