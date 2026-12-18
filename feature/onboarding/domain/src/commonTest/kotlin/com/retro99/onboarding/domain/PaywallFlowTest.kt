package com.retro99.onboarding.domain

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PaywallFlowTest {
    private val prefs = InMemoryPreferences()
    private val flags = InMemoryOnboardingFlags(PaywallConfig(enabled = true))
    private val events = mutableListOf<OnboardingEvent>()
    private val defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "i" }, { Variant.Fr })
    private fun controller() = OnboardingController(OnboardingStore(prefs), defaults, flags, { 40 }, { events += it })

    @Test
    fun `plan sits between look and done only when enabled`() {
        assertEquals(listOf("look", "plan", "done"), OnboardingFlow(true).steps.map { it.id }.takeLast(3))
        assertFalse(StepId.Plan in OnboardingFlow(false).steps)
        assertEquals(StepId.Plan, OnboardingFlow(true).nextOf(StepId.Look))
        assertEquals(StepId.Done, OnboardingFlow(false).nextOf(StepId.Look))
    }

    @Test
    fun `release default has the paywall off`() {
        assertFalse(PaywallConfig().enabled)
        assertFalse(InMemoryOnboardingFlags().paywall().enabled)
    }

    @Test
    fun `skip passes through plan then the library`() {
        val c = controller().also { it.start() }
        c.confirmSkip()
        assertEquals(StepId.Plan, c.state.value.stepId)
        assertEquals(StepId.Home, c.state.value.returnTo)
        c.next()
        assertEquals(StepId.Home, c.state.value.stepId)
        assertTrue(c.state.value.skipped && c.state.value.finished)
    }

    @Test
    fun `not now on plan picks free and continues`() {
        val c = controller().also { it.start(); it.go(StepId.Plan) }
        c.choosePlan(PaywallPlans.FREE_ID)
        c.next()
        assertEquals(PaywallPlans.FREE_ID, c.state.value.plan)
        assertEquals(StepId.Done, c.state.value.stepId)
        assertTrue(OnboardingEvent.PlanChosen("free") in events)
    }

    @Test
    fun `a saved plan step resumes at done when the paywall is switched off`() {
        controller().also { it.start(); it.go(StepId.Plan) }
        flags.paywall = PaywallConfig(enabled = false)
        val c = controller().also { it.start() }
        assertEquals(StepId.Done, c.state.value.stepId)
    }

    @Test
    fun `debug paywall switch parses its three modes`() {
        assertEquals(DebugPaywall.Off, DebugOnboarding.parse("force").paywall)
        assertEquals(DebugPaywall.Success, DebugOnboarding.parse("force,paywall").paywall)
        assertEquals(DebugPaywall.Reject, DebugOnboarding.parse("paywall=reject").paywall)
        assertEquals(DebugPaywall.Cancel, DebugOnboarding.parse("paywall=cancel").paywall)
        assertEquals(DebugPaywall.Off, DebugOnboarding.parse("paywall=bogus").paywall)
    }

    @Test
    fun `a release build ignores the paywall switch`() {
        assertEquals(DebugPaywall.Off, DebugOnboarding.forBuild(false, "paywall").paywall)
        assertEquals(DebugPaywall.Success, DebugOnboarding.forBuild(true, "paywall").paywall)
    }
}
