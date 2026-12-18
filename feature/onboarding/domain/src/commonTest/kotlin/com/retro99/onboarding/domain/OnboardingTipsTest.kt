package com.retro99.onboarding.domain

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.preferences.api.PreferencesKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingTipsTest {
    private val prefs = InMemoryPreferences()
    private val store = OnboardingStore(prefs)
    private val defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "i" }, { Variant.Fr })
    private val tips = listOf(StepId.Notes, StepId.Tour, StepId.Cloud)

    private fun saved(finished: Boolean = false, skipped: Boolean = false, seen: List<StepId> = emptyList()) =
        store.save(store.load(defaults).copy(finished = finished, skipped = skipped, tipsSeen = seen, stepId = StepId.Home))

    @Test
    fun `an install that never saw setup has no tip cards`() {
        assertNull(store.peekTips())
        assertEquals(emptyList(), OnboardingTips.cards(store.peekTips()))
    }

    @Test
    fun `a finished setup shows the three cards in order unseen`() {
        saved(finished = true)
        assertEquals(tips.map { TipCard(it, false) }, OnboardingTips.cards(store.peekTips()))
    }

    @Test
    fun `a skipped setup shows the cards too`() {
        saved(skipped = true)
        assertEquals(tips, OnboardingTips.cards(store.peekTips()).map { it.tip })
    }

    @Test
    fun `a setup still running shows no cards`() {
        saved()
        assertEquals(emptyList(), OnboardingTips.cards(store.peekTips()))
    }

    @Test
    fun `a seen tip carries a check`() {
        saved(finished = true, seen = listOf(StepId.Tour))
        assertEquals(listOf(false, true, false), OnboardingTips.cards(store.peekTips()).map { it.seen })
    }

    @Test
    fun `cards go away once all three are seen`() {
        saved(finished = true, seen = tips)
        assertEquals(emptyList(), OnboardingTips.cards(store.peekTips()))
    }

    @Test
    fun `corrupt saved state shows no cards`() {
        prefs.putString(PreferencesKey.OnboardingState, "{not json")
        assertNull(store.peekTips())
        prefs.putString(PreferencesKey.OnboardingState, """{"finished":true}""")
        assertNull(store.peekTips())
    }

    @Test
    fun `marking a tip seen keeps every other saved field`() {
        saved(finished = true)
        val before = store.load(defaults)
        store.markTipSeen(StepId.Notes)
        store.markTipSeen(StepId.Notes)
        assertEquals(before.copy(tipsSeen = listOf(StepId.Notes)), store.load(defaults))
    }

    @Test
    fun `marking a tip seen with no saved setup saves nothing`() {
        store.markTipSeen(StepId.Notes)
        assertNull(prefs.getStringOrNull(PreferencesKey.OnboardingState))
    }

    @Test
    fun `only the three tips can be marked`() {
        saved(finished = true)
        store.markTipSeen(StepId.Look)
        assertTrue(store.load(defaults).tipsSeen.isEmpty())
    }
}
