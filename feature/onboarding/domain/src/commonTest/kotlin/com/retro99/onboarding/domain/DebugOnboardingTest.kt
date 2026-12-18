package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DebugOnboardingTest {
    @Test
    fun `nothing set changes nothing`() {
        val d = DebugOnboarding.parse(null)
        assertFalse(d.force)
        assertNull(d.theme)
        assertNull(d.variant)
        assertEquals(DebugOnboarding.None, DebugOnboarding.parse(""))
    }

    @Test
    fun `force with a mode and a book`() {
        val d = DebugOnboarding.parse("force,eink,book=md")
        assertTrue(d.force)
        assertEquals(OnboardingTheme.Eink, d.theme)
        assertEquals(Variant.Fr, d.variant)
    }

    @Test
    fun `a mode alone and junk are read piece by piece`() {
        val d = DebugOnboarding.parse(" day , nonsense, book=zz ")
        assertFalse(d.force)
        assertEquals(OnboardingTheme.Day, d.theme)
        assertNull(d.variant)
    }

    @Test
    fun `speed and voice for device checks`() {
        val d = DebugOnboarding.parse("force,speed=0.5,voice=theo")
        assertEquals(0.5f, d.speed)
        assertEquals(VoiceId.Theo, d.voice)
        assertNull(DebugOnboarding.parse("speed=fast,voice=zed").speed)
        assertNull(DebugOnboarding.parse("speed=fast,voice=zed").voice)
        assertNull(DebugOnboarding.forBuild(false, "speed=3").speed)
    }
}
