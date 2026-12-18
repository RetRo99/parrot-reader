package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingNavTest {
    private val plain = OnboardingFlow(paywallEnabled = false)
    private val paid = OnboardingFlow(paywallEnabled = true)
    private val start = OnboardingState(
        theme = OnboardingTheme.Night, modeReason = ModeReason.System, book = Variant.Fr,
        installId = "i", variant = Variant.Fr,
    )

    @Test
    fun `go sets the step and the return target`() {
        val s = OnboardingNav.go(start, StepId.Voice, returnTo = StepId.Done)
        assertEquals(StepId.Voice, s.stepId)
        assertEquals(StepId.Done, s.returnTo)
    }

    @Test
    fun `go without a return target clears the old one`() {
        val s = OnboardingNav.go(OnboardingNav.go(start, StepId.Voice, StepId.Done), StepId.Look)
        assertNull(s.returnTo)
    }

    @Test
    fun `reaching a main step records it once in seen`() {
        val s = OnboardingNav.go(OnboardingNav.go(start, StepId.Book), StepId.Book)
        assertEquals(listOf(StepId.Book), s.seen)
    }

    @Test
    fun `a tip or home is not recorded in seen`() {
        assertEquals(emptyList(), OnboardingNav.go(start, StepId.Notes).seen)
        assertEquals(emptyList(), OnboardingNav.go(start, StepId.Home).seen)
    }

    @Test
    fun `next moves to the next flow step`() {
        val s = OnboardingNav.next(start, plain)
        assertEquals(StepId.Book, s.stepId)
        assertEquals(listOf(StepId.Book), s.seen)
        assertEquals(StepId.Plan, OnboardingNav.next(start.copy(stepId = StepId.Look), paid).stepId)
        assertEquals(StepId.Done, OnboardingNav.next(start.copy(stepId = StepId.Look), plain).stepId)
    }

    @Test
    fun `next on done stays put`() {
        assertEquals(StepId.Done, OnboardingNav.next(start.copy(stepId = StepId.Done), plain).stepId)
    }

    @Test
    fun `back moves to the previous flow step`() {
                assertEquals(StepId.Voice, OnboardingNav.back(start.copy(stepId = StepId.Look), plain).stepId)
        assertEquals(StepId.Look, OnboardingNav.back(start.copy(stepId = StepId.Plan), paid).stepId)
    }

    @Test
    fun `back on welcome stays put and on done goes to look`() {
        assertEquals(StepId.Welcome, OnboardingNav.back(start, plain).stepId)
        assertEquals(StepId.Look, OnboardingNav.back(start.copy(stepId = StepId.Done), plain).stepId)
    }

    @Test
    fun `changing a choice from the summary returns to done and clears the target`() {
        val editing = OnboardingNav.go(start.copy(stepId = StepId.Done), StepId.Voice, returnTo = StepId.Done)
        val s = OnboardingNav.next(editing, plain)
        assertEquals(StepId.Done, s.stepId)
        assertNull(s.returnTo)
    }

    @Test
    fun `back from a step opened from the summary also returns to done`() {
        val editing = OnboardingNav.go(start.copy(stepId = StepId.Done), StepId.Book, returnTo = StepId.Done)
        val s = OnboardingNav.back(editing, plain)
        assertEquals(StepId.Done, s.stepId)
        assertNull(s.returnTo)
    }

    @Test
    fun `change mode goes to welcome and returns to look`() {
        val onLook = start.copy(stepId = StepId.Look)
        val changing = OnboardingNav.go(onLook, StepId.Welcome, returnTo = StepId.Look)
        assertEquals(StepId.Welcome, changing.stepId)
        val s = OnboardingNav.next(changing, plain)
        assertEquals(StepId.Look, s.stepId)
        assertNull(s.returnTo)
        val viaBack = OnboardingNav.back(changing, plain)
        assertEquals(StepId.Look, viaBack.stepId)
        assertNull(viaBack.returnTo)
    }

    @Test
    fun `a tip goes back to home`() {
        val tip = OnboardingNav.go(start.copy(stepId = StepId.Home, finished = true), StepId.Notes, returnTo = StepId.Home)
        val s = OnboardingNav.back(tip, plain)
        assertEquals(StepId.Home, s.stepId)
        assertNull(s.returnTo)
    }

    @Test
    fun `a tip goes home even without a return target`() {
        assertEquals(StepId.Home, OnboardingNav.back(start.copy(stepId = StepId.Tour), plain).stepId)
        assertEquals(StepId.Home, OnboardingNav.next(start.copy(stepId = StepId.Cloud), plain).stepId)
    }

    @Test
    fun `finish owes the chosen starter book and no book owes nothing`() {
        assertTrue(OnboardingNav.finish(start.copy(book = Variant.Fr)).starterPending)
        assertFalse(OnboardingNav.finish(start.copy(book = null)).starterPending)
    }

    @Test
    fun `finish sets finished and lands on home`() {
        val s = OnboardingNav.finish(start.copy(stepId = StepId.Done, returnTo = StepId.Look))
        assertTrue(s.finished)
        assertEquals(StepId.Home, s.stepId)
        assertNull(s.returnTo)
    }

    @Test
    fun `a tip seen is recorded once`() {
        val s = OnboardingNav.markTipSeen(OnboardingNav.markTipSeen(start, StepId.Notes), StepId.Notes)
        assertEquals(listOf(StepId.Notes), s.tipsSeen)
    }
}

class OnboardingResumeTest {
    private val plain = OnboardingFlow(paywallEnabled = false)
    private val paid = OnboardingFlow(paywallEnabled = true)
    private val start = OnboardingState(
        theme = OnboardingTheme.Night, modeReason = ModeReason.System, book = Variant.Fr,
        installId = "i", variant = Variant.Fr,
    )

    @Test
    fun `resume keeps a step that still applies`() {
        assertEquals(StepId.Voice, OnboardingNav.resume(start.copy(stepId = StepId.Voice), plain).stepId)
        assertEquals(StepId.Plan, OnboardingNav.resume(start.copy(stepId = StepId.Plan), paid).stepId)
    }

    @Test
    fun `paywall switched off while saved at plan moves to done`() {
        assertEquals(StepId.Done, OnboardingNav.resume(start.copy(stepId = StepId.Plan), plain).stepId)
    }

    @Test
    fun `a finished setup opens the library`() {
        val s = OnboardingNav.resume(start.copy(stepId = StepId.Voice, finished = true, returnTo = StepId.Done), plain)
        assertEquals(StepId.Home, s.stepId)
        assertNull(s.returnTo)
    }

    @Test
    fun `a return target that no longer applies moves on too`() {
        val s = OnboardingNav.resume(start.copy(stepId = StepId.Welcome, returnTo = StepId.Plan), plain)
        assertEquals(StepId.Done, s.returnTo)
    }

    @Test
    fun `resume leaves the other fields alone`() {
        val saved = start.copy(stepId = StepId.Plan, seen = listOf(StepId.Welcome), voice = VoiceId.Mira, skipped = true)
        val s = OnboardingNav.resume(saved, plain)
        assertEquals(saved.copy(stepId = StepId.Done), s)
    }

    @Test
    fun `an unfinished setup saved on a tip resumes on done and on home restarts at welcome`() {
        assertEquals(StepId.Done, OnboardingNav.resume(start.copy(stepId = StepId.Notes), plain).stepId)
        assertEquals(StepId.Welcome, OnboardingNav.resume(start.copy(stepId = StepId.Home), plain).stepId)
    }
}
