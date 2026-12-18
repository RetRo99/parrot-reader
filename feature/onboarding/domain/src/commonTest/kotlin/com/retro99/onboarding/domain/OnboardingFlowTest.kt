package com.retro99.onboarding.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingFlowTest {
    private val plain = OnboardingFlow(paywallEnabled = false)
    private val paid = OnboardingFlow(paywallEnabled = true)

    @Test
    fun `without the paywall there are five steps`() {
        assertEquals(
            listOf(StepId.Welcome, StepId.Book, StepId.Voice, StepId.Look, StepId.Done),
            plain.steps,
        )
    }

    @Test
    fun `with the paywall plan sits between look and done`() {
        assertEquals(
            listOf(StepId.Welcome, StepId.Book, StepId.Voice, StepId.Look, StepId.Plan, StepId.Done),
            paid.steps,
        )
    }

    @Test
    fun `the counter counts only steps in the flow`() {
        assertEquals("1 of 5", plain.counter(StepId.Welcome)?.label)
        assertEquals("2 of 5", plain.counter(StepId.Book)?.label)
        assertEquals("5 of 5", plain.counter(StepId.Done)?.label)
        assertEquals("2 of 6", paid.counter(StepId.Book)?.label)
        assertEquals("5 of 6", paid.counter(StepId.Plan)?.label)
        assertEquals("6 of 6", paid.counter(StepId.Done)?.label)
    }

    @Test
    fun `plan has no counter when the paywall is off`() {
        assertNull(plain.counter(StepId.Plan))
    }

    @Test
    fun `tips and home have no counter`() {
        listOf(StepId.Notes, StepId.Tour, StepId.Cloud, StepId.Home).forEach {
            assertNull(paid.counter(it), it.id)
        }
    }

    @Test
    fun `back is hidden on welcome only and on done in a replay`() {
        assertFalse(plain.backVisible(StepId.Welcome))
        assertTrue(plain.backVisible(StepId.Done))
        assertFalse(OnboardingFlow(paywallEnabled = false, replay = true).backVisible(StepId.Done))
        assertTrue(plain.backVisible(StepId.Book))
        assertTrue(plain.backVisible(StepId.Look))
        assertTrue(paid.backVisible(StepId.Plan))
    }

    @Test
    fun `back shows on a tip`() {
        assertTrue(plain.backVisible(StepId.Notes))
    }

    @Test
    fun `neighbours follow the current conditions`() {
        assertEquals(StepId.Done, plain.nextOf(StepId.Look))
        assertEquals(StepId.Plan, paid.nextOf(StepId.Look))
        assertEquals(StepId.Look, paid.previousOf(StepId.Plan))
        assertEquals(StepId.Look, plain.previousOf(StepId.Done))
        assertNull(plain.nextOf(StepId.Done))
        assertNull(plain.previousOf(StepId.Welcome))
    }

    @Test
    fun `contains tells whether a step applies`() {
        assertFalse(plain.contains(StepId.Plan))
        assertTrue(paid.contains(StepId.Plan))
        assertFalse(paid.contains(StepId.Home))
    }

    @Test
    fun `a step outside the flow has no neighbours`() {
        assertNull(plain.nextOf(StepId.Plan))
        assertNull(plain.nextOf(StepId.Home))
        assertNull(plain.previousOf(StepId.Plan))
    }

    // QA-BUG-2670: the replayed tour shows the setup without anything that imports, downloads or buys.
    @Test
    fun `the replayed tour has only welcome look and done`() {
        val replay = OnboardingFlow(paywallEnabled = true, replay = true)
        assertEquals(listOf(StepId.Welcome, StepId.Look, StepId.Done), replay.steps)
        assertEquals(StepId.Look, replay.nextOf(StepId.Welcome))
    }
}
