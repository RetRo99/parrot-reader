package com.retro99.onboarding.domain

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** R7 (design 2026-11-28): five steps, six with the paywall; old saved step ids resume where the new flow says. */
class R7FlowAndResumeTest {
    private val defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install-1" }, { Variant.Fr })

    @Test
    fun `without the paywall the flow is welcome book voice look done`() {
        assertEquals(listOf("welcome", "book", "voice", "look", "done"), OnboardingFlow(paywallEnabled = false).steps.map { it.id })
    }

    @Test
    fun `with the paywall plan sits between look and done in six steps`() {
        assertEquals(listOf("welcome", "book", "voice", "look", "plan", "done"), OnboardingFlow(paywallEnabled = true).steps.map { it.id })
    }

    @Test
    fun `the counter says 2 of 5 on the book step and 6 of 6 on done with the paywall`() {
        assertEquals("1 of 5", OnboardingFlow(false).counter(StepId.Welcome)?.label)
        assertEquals("2 of 5", OnboardingFlow(false).counter(StepId.Book)?.label)
        assertEquals("3 of 5", OnboardingFlow(false).counter(StepId.Voice)?.label)
        assertEquals("6 of 6", OnboardingFlow(true).counter(StepId.Done)?.label)
    }

    @Test
    fun `continue on welcome goes to the book step and back from it to welcome`() {
        val flow = OnboardingFlow(false)
        assertEquals(StepId.Book, flow.nextOf(StepId.Welcome))
        assertEquals(StepId.Welcome, flow.previousOf(StepId.Book))
        assertEquals(StepId.Voice, flow.nextOf(StepId.Book))
    }

    @Test
    fun `the tips are never steps of setup`() {
        listOf(true, false).forEach { paywall ->
            OnboardingTips.all.forEach { tip -> assertFalse(OnboardingFlow(paywall).contains(tip), "${tip.id} paywall=$paywall") }
        }
    }

    @Test
    fun `after finish or skip the library shows all three tip cards`() {
        listOf(TipsSnapshot(true, false, emptyList()), TipsSnapshot(false, true, emptyList())).forEach {
            assertEquals(listOf("notes", "tour", "cloud"), OnboardingTips.cards(it).map { c -> c.tip.id })
        }
    }

    private fun resumeFrom(savedStep: String, paywall: Boolean = false, finished: Boolean = false): OnboardingState {
        val prefs = InMemoryPreferences()
        prefs.putString(PreferencesKey.OnboardingState, """{"stepId":"$savedStep","seen":["welcome","listen"],"finished":$finished,"installId":"i","variant":"md"}""")
        val c = OnboardingController(OnboardingStore(prefs), defaults, InMemoryOnboardingFlags(PaywallConfig(enabled = paywall)), { 0 }, {})
        c.start()
        return c.state.value
    }

    @Test
    fun `a saved listen step resumes on the book step`() {
        assertEquals("book", resumeFrom("listen").stepId.id)
        assertEquals("book", resumeFrom("listen", paywall = true).stepId.id)
    }

    @Test
    fun `listen is dropped from the seen steps`() {
        assertEquals(listOf("welcome"), resumeFrom("book").seen.map { it.id })
    }

    @Test
    fun `every kept step id resumes on itself`() {
        listOf("welcome", "book", "voice", "look", "done").forEach { assertEquals(it, resumeFrom(it).stepId.id, it) }
        assertEquals("plan", resumeFrom("plan", paywall = true).stepId.id)
    }

    @Test
    fun `plan with the paywall off resumes on done`() = assertEquals("done", resumeFrom("plan").stepId.id)

    @Test
    fun `a tip saved as the step resumes on done`() {
        listOf("notes", "tour", "cloud").forEach { assertEquals("done", resumeFrom(it).stepId.id, it) }
    }

    @Test
    fun `a finished setup opens the library whatever step was saved`() {
        listOf("listen", "notes", "done").forEach { assertEquals("home", resumeFrom(it, finished = true).stepId.id, it) }
    }

    @Test
    fun `an unknown step id starts at welcome`() = assertEquals("welcome", resumeFrom("somewhere").stepId.id)

    @Test
    fun `home saved before setup finished starts at welcome`() = assertEquals("welcome", resumeFrom("home").stepId.id)

    @Test
    fun `home saved after setup finished opens the library`() = assertEquals("home", resumeFrom("home", finished = true).stepId.id)

    @Test
    fun `no saved setup starts at welcome`() {
        val c = OnboardingController(OnboardingStore(InMemoryPreferences()), defaults, InMemoryOnboardingFlags(PaywallConfig(enabled = false)), { 0 }, {})
        c.start()
        assertEquals("welcome", c.state.value.stepId.id)
    }

    @Test
    fun `a saved listen step still counts as a real setup for the gate`() {
        val prefs = InMemoryPreferences()
        prefs.putString(PreferencesKey.OnboardingState, """{"stepId":"listen","finished":false}""")
        assertEquals(false, OnboardingStore(prefs).peekFinished())
        assertTrue(OnboardingStore(prefs).peekTips() != null)
    }
}
