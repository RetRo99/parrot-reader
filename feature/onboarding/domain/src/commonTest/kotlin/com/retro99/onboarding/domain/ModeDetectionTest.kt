package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModeDetectionTest {
    private fun detect(maker: String?, model: String?, dark: Boolean, saved: ModeChoice? = null) =
        ModeDetection.detect(maker, model, dark, saved)

    @Test
    fun `an e-ink device gets eink with reason device`() {
        assertEquals(ModeChoice(OnboardingTheme.Eink, ModeReason.Device), detect("ONYX", "BOOX Note Air", dark = false))
    }

    @Test
    fun `an e-ink device wins over the system dark setting`() {
        assertEquals(OnboardingTheme.Eink, detect("Onyx", "Poke4", dark = true).theme)
    }

    @Test
    fun `a dark system gets night with reason system`() {
        assertEquals(ModeChoice(OnboardingTheme.Night, ModeReason.System), detect("samsung", "SM-S921B", dark = true))
    }

    @Test
    fun `a light system gets day with reason system`() {
        assertEquals(ModeChoice(OnboardingTheme.Day, ModeReason.System), detect("Google", "Pixel 8", dark = false))
    }

    @Test
    fun `a saved mode wins over an e-ink device`() {
        val saved = ModeChoice(OnboardingTheme.Day, ModeReason.User)
        assertEquals(saved, detect("Onyx", "BOOX", dark = true, saved = saved))
    }

    @Test
    fun `a saved mode wins over the system setting`() {
        val saved = ModeChoice(OnboardingTheme.Night, ModeReason.User)
        assertEquals(saved, detect("Google", "Pixel 8", dark = false, saved = saved))
    }

    @Test
    fun `a saved mode keeps its own reason`() {
        val saved = ModeChoice(OnboardingTheme.Eink, ModeReason.Device)
        assertEquals(saved, detect("Google", "Pixel 8", dark = false, saved = saved))
    }

    @Test
    fun `every maker on the list is recognised`() {
        listOf("Onyx", "Rakuten Kobo", "PocketBook", "reMarkable", "Bigme", "Meebook").forEach {
            assertTrue(EinkDevices.matches(it, "X1"), it)
        }
        assertTrue(EinkDevices.matches("Amazon", "Kindle Scribe"))
        assertTrue(EinkDevices.matches("Hisense", "A5 Pro CC"))
    }

    @Test
    fun `matching ignores case and spaces around`() {
        assertTrue(EinkDevices.matches("  ONYX ", "x"))
        assertTrue(EinkDevices.matches("amazon", "KINDLE Oasis"))
    }

    @Test
    fun `an ordinary device from a mixed maker is not e-ink`() {
        assertFalse(EinkDevices.matches("Amazon", "KFTRWI"))
        assertFalse(EinkDevices.matches("Hisense", "HLTE556N"))
    }

    @Test
    fun `unknown or missing values are not e-ink`() {
        assertFalse(EinkDevices.matches(null, null))
        assertFalse(EinkDevices.matches("", ""))
        assertFalse(EinkDevices.matches("Google", "Pixel 8"))
        assertEquals(OnboardingTheme.Night, detect(null, null, dark = true).theme)
    }
}
