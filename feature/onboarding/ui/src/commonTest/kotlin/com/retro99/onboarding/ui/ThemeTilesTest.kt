package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeTilesTest {
    private fun state(theme: OnboardingTheme, reason: ModeReason) =
        OnboardingState(theme = theme, modeReason = reason, book = null, installId = "i", variant = Variant.Fr)

    @Test fun `the system pick keeps its tag after the user chooses another mode`() {
        val detected = ModeChoice(OnboardingTheme.Night, ModeReason.System)
        assertEquals(detected, suggestedMode(state(OnboardingTheme.Night, ModeReason.System), detected))
        assertEquals(detected, suggestedMode(state(OnboardingTheme.Day, ModeReason.User), detected))
    }

    @Test fun `an e-ink screen's pick keeps the device tag`() {
        val detected = ModeChoice(OnboardingTheme.Eink, ModeReason.Device)
        assertEquals(detected, suggestedMode(state(OnboardingTheme.Day, ModeReason.User), detected))
    }

    @Test fun `without a detected mode the untouched state is its own suggestion`() {
        assertEquals(ModeChoice(OnboardingTheme.Day, ModeReason.System), suggestedMode(state(OnboardingTheme.Day, ModeReason.System), null))
    }

    @Test fun `without a detected mode a chosen mode has no tag`() {
        assertNull(suggestedMode(state(OnboardingTheme.Day, ModeReason.User), null))
    }

    @Test fun `the middle gives way first and the choices keep their height`() {
        val roomy = zoneHeights(available = 700, top = 100, gapAbove = 24, controls = 150, previewMin = 96)
        assertEquals(426, roomy.preview)
        assertEquals(700, roomy.total)
        val cramped = zoneHeights(available = 300, top = 100, gapAbove = 24, controls = 150, previewMin = 96)
        assertEquals(96, cramped.preview)
        assertEquals(370, cramped.total)
    }
}
