package com.retro99.onboarding.domain

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingGateTest {
    private fun show(
        savedFinished: Boolean? = null,
        usedBefore: Boolean = false,
        openLibrary: Boolean = false,
        forced: Boolean = false,
    ) = OnboardingGate.shouldShow(savedFinished, usedBefore, openLibrary, forced)

    @Test
    fun `a fresh install shows onboarding`() = assertTrue(show())

    @Test
    fun `a finished setup never shows it again`() = assertFalse(show(savedFinished = true))

    @Test
    fun `an unfinished setup resumes on a clean install`() = assertTrue(show(savedFinished = false))

    @Test
    fun `a used install with no saved setup or a finished one never sees setup`() {
        for (saved in listOf(null, true)) {
            assertFalse(show(savedFinished = saved, usedBefore = true), "usedBefore saved=$saved")
            assertFalse(show(savedFinished = saved, openLibrary = true), "openLibrary saved=$saved")
        }
    }

    @Test
    fun `setup that really started resumes even after a book was added`() {
        assertTrue(show(savedFinished = false, openLibrary = true))
        assertTrue(show(savedFinished = false, usedBefore = true, openLibrary = true))
    }

    @Test
    fun `an existing install with books goes straight to the library`() = assertFalse(show(openLibrary = true))

    @Test
    fun `an install with used keys is existing`() = assertFalse(show(usedBefore = true))

    @Test
    fun `a debug force shows it even after it finished`() = assertTrue(show(savedFinished = true, openLibrary = true, forced = true))

    @Test
    fun `peek reads nothing from an empty store and the finished flag only from a real saved setup`() {
        val prefs = InMemoryPreferences()
        assertEquals(null, OnboardingStore(prefs).peekFinished())
        prefs.putString(PreferencesKey.OnboardingState, """{"stepId":"look","finished":true}""")
        assertEquals(true, OnboardingStore(prefs).peekFinished())
        prefs.putString(PreferencesKey.OnboardingState, """{"stepId":"book","finished":false}""")
        assertEquals(false, OnboardingStore(prefs).peekFinished())
    }

    @Test
    fun `peek counts corrupt or finished-less or step-less JSON as no saved state`() {
        val prefs = InMemoryPreferences()
        for (raw in listOf("not json", "{}", """{"stepId":"book"}""", """{"finished":false}""", """{"stepId":"nowhere","finished":false}""", "[1]")) {
            prefs.putString(PreferencesKey.OnboardingState, raw)
            assertEquals(null, OnboardingStore(prefs).peekFinished(), raw)
        }
    }

    @Test
    fun `debug force counts only in a debug build`() {
        assertTrue(DebugOnboarding.forBuild(isDebug = true, raw = "force").force)
        assertFalse(DebugOnboarding.forBuild(isDebug = false, raw = "force,eink,book=md").force)
        assertEquals(DebugOnboarding.None, DebugOnboarding.forBuild(isDebug = false, raw = "force,eink"))
    }
}
