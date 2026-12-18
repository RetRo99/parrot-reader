package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingSkipTest {
    private val plain = OnboardingFlow(paywallEnabled = false)
    private val paid = OnboardingFlow(paywallEnabled = true)
    private val start = OnboardingState(
        theme = OnboardingTheme.Night, modeReason = ModeReason.System, book = Variant.Fr,
        installId = "i", variant = Variant.Fr,
    )

    @Test
    fun `skip shows on every main step except done`() {
        listOf(StepId.Welcome, StepId.Book, StepId.Voice, StepId.Look, StepId.Plan).forEach {
            assertTrue(OnboardingSkip.isVisible(start.copy(stepId = it)), it.id)
        }
        assertFalse(OnboardingSkip.isVisible(start.copy(stepId = StepId.Done)))
    }

    @Test
    fun `skip is hidden once finished`() {
        assertFalse(OnboardingSkip.isVisible(start.copy(finished = true)))
    }

    @Test
    fun `skip is hidden on a step opened from the summary or library`() {
        assertFalse(OnboardingSkip.isVisible(start.copy(stepId = StepId.Voice, returnTo = StepId.Done)))
        assertFalse(OnboardingSkip.isVisible(start.copy(stepId = StepId.Welcome, returnTo = StepId.Look)))
    }

    @Test
    fun `skip is hidden on tips and home`() {
        assertFalse(OnboardingSkip.isVisible(start.copy(stepId = StepId.Notes)))
        assertFalse(OnboardingSkip.isVisible(start.copy(stepId = StepId.Home)))
    }

    @Test
    fun `the dialog body matches the spec text for the defaults`() {
        assertEquals(
            "Parrot will start with **Frankenstein** as your first book, Heart at 1× (the voice downloads in the background), " +
                "Night mode and text size 18. You can change any of it later in Settings.",
            OnboardingSkip.dialogBody(start),
        )
    }

    @Test
    fun `the dialog names the book that is shipped and added`() {
        assertTrue(OnboardingSkip.dialogBody(start.copy(book = Variant.Fr)).contains("**Frankenstein**"))
    }

    @Test
    fun `the dialog body follows the current choices`() {
        val s = start.copy(
            book = Variant.Fr, voice = VoiceId.Theo, speed = 1.25f, theme = OnboardingTheme.Eink, textSize = 22,
        )
        assertEquals(
            "Parrot will start with **Frankenstein** as your first book, Michael at 1.25× (the voice downloads in the background), " +
                "E-ink mode and text size 22. You can change any of it later in Settings.",
            OnboardingSkip.dialogBody(s),
        )
    }

    @Test
    fun `the dialog body words speed as the voice step does`() {
        assertTrue("Heart at 1.5×" in OnboardingSkip.dialogBody(start.copy(speed = 1.5f)))
        assertTrue("Heart at 3×" in OnboardingSkip.dialogBody(start.copy(speed = 3.0f)))
        assertTrue("Heart at 0.75×" in OnboardingSkip.dialogBody(start.copy(speed = 0.75f)))
    }

    @Test
    fun `the dialog body has its own wording with no book`() {
        assertEquals(
            "Parrot will start with no book yet (add one from Books when you're ready), Heart at 1× " +
                "(the voice downloads in the background), Day mode and text size 18. You can change any of it later in Settings.",
            OnboardingSkip.dialogBody(start.copy(book = null, theme = OnboardingTheme.Day)),
        )
    }

    @Test
    fun `the dialog body names the text size without a developer unit`() {
        val body = OnboardingSkip.dialogBody(start)
        assertTrue("text size 18" in body, body)
        assertTrue(" sp" !in body && " px" !in body, body)
    }

    @Test
    fun `confirm without the paywall ends setup and lands on the library`() {
        val r = OnboardingSkip.confirm(start.copy(stepId = StepId.Book, voice = VoiceId.Mira), plain)
        assertTrue(r.state.skipped)
        assertTrue(r.state.finished)
        assertEquals(StepId.Home, r.state.stepId)
        assertEquals(null, r.state.returnTo)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.Skip(StepId.Book)), r.events)
        assertEquals(VoiceId.Mira, r.downloadIntent)
    }

    @Test
    fun `confirm goes through plan first when the paywall is on and shows on skip`() {
        val r = OnboardingSkip.confirm(start.copy(stepId = StepId.Voice), paid)
        assertEquals(StepId.Plan, r.state.stepId)
        assertEquals(StepId.Home, r.state.returnTo)
        assertTrue(r.state.skipped)
        assertFalse(r.state.finished)
    }

    @Test
    fun `plan is passed through only once`() {
        val r = OnboardingSkip.confirm(start.copy(stepId = StepId.Plan), paid)
        assertEquals(StepId.Home, r.state.stepId)
        assertTrue(r.state.finished)
        assertEquals(null, r.state.returnTo)
    }

    @Test
    fun `confirm skips plan when showOnSkip is off`() {
        val r = OnboardingSkip.confirm(start.copy(stepId = StepId.Voice), OnboardingFlow(paywallEnabled = true, showOnSkip = false))
        assertEquals(StepId.Home, r.state.stepId)
        assertTrue(r.state.finished)
    }

    @Test
    fun `after the skip plan step continue lands on the library`() {
        val atPlan = OnboardingSkip.confirm(start.copy(stepId = StepId.Voice), paid).state
        val s = OnboardingNav.next(atPlan, paid)
        assertEquals(StepId.Home, s.stepId)
        assertEquals(null, s.returnTo)
        assertTrue(s.finished && s.skipped)
        assertFalse(OnboardingSkip.isVisible(atPlan))
    }

    @Test
    fun `the dialog names the book whose file is added`() {
        assertEquals("frankenstein.epub", Variant.Fr.starterFile())
        assertTrue(OnboardingSkip.dialogBody(start.copy(book = Variant.Fr)).contains("**${StarterBooks.of(Variant.Fr).title}**"))
    }

    @Test
    fun `confirming a skip with a book marks the starter book as owed and with no book does not`() {
        assertTrue(OnboardingSkip.confirm(start.copy(book = Variant.Fr), plain).state.starterPending)
        assertFalse(OnboardingSkip.confirm(start.copy(book = null), plain).state.starterPending)
    }

    @Test
    fun `a skipped user sent home from a step other than Plan is not finished by the skip rule`() {
        val skippedAway = start.copy(skipped = true, stepId = StepId.Voice, returnTo = StepId.Home)
        val next = OnboardingNav.next(skippedAway, plain)
        assertFalse(next.finished)
        assertEquals(StepId.Home, next.stepId)
    }
}
