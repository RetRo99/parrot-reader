package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingFlow
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShellModelTest {
    private fun state(step: StepId, seen: List<StepId> = emptyList(), returnTo: StepId? = null, finished: Boolean = false) =
        OnboardingState(
            stepId = step, seen = seen, returnTo = returnTo, theme = OnboardingTheme.Night, modeReason = ModeReason.System,
            book = Variant.Fr, installId = "i", variant = Variant.Fr, finished = finished,
        )

    private val flow = OnboardingFlow(paywallEnabled = false)

    @Test
    fun `welcome has counter one of five no back and skip`() {
        val m = shellModel(state(StepId.Welcome), flow)
        assertEquals("1 of 5", m.counter?.label)
        assertFalse(m.showBack)
        assertTrue(m.showSkip)
    }

    @Test
    fun `a middle step has back and skip`() {
        val m = shellModel(state(StepId.Look), flow)
        assertEquals("4 of 5", m.counter?.label)
        assertTrue(m.showBack)
        assertTrue(m.showSkip)
    }

    @Test
    fun `done has back and no skip`() {
        val m = shellModel(state(StepId.Done), flow)
        assertTrue(m.showBack)
        assertFalse(m.showSkip)
    }

    @Test
    fun `a step opened from the summary has back but no skip`() {
        val m = shellModel(state(StepId.Look, returnTo = StepId.Done), flow)
        assertTrue(m.showBack)
        assertFalse(m.showSkip)
    }

    @Test
    fun `welcome opened from text size can go back to it`() {
        assertTrue(shellModel(state(StepId.Welcome, returnTo = StepId.Look), flow).showBack)
    }

    @Test
    fun `the paywall adds a sixth step`() {
        assertEquals("6 of 6", shellModel(state(StepId.Done), OnboardingFlow(true)).counter?.label)
    }

    @Test
    fun `home has no counter`() = assertNull(shellModel(state(StepId.Home), flow).counter)

    @Test
    fun `step list marks reached steps tappable and the current one`() {
        val m = shellModel(state(StepId.Look, seen = listOf(StepId.Welcome, StepId.Book, StepId.Voice, StepId.Look)), flow)
        assertEquals(flow.steps, m.stepList.map { it.step })
        assertEquals(listOf(true, true, true, true, false), m.stepList.map { it.tappable })
        assertEquals(StepId.Look, m.stepList.single { it.current }.step)
    }

    @Test
    fun `the current step is tappable even before it is in seen`() {
        val m = shellModel(state(StepId.Welcome), flow)
        assertTrue(m.stepList.first().tappable)
        assertFalse(m.stepList.last().tappable)
    }
}
