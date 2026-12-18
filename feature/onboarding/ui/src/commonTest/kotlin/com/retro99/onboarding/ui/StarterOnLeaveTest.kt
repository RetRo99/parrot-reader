package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.Variant
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which classic each way out of setup adds, decided from the book picked now (QA-BUG-2872, QA-BUG-2875). */
class StarterOnLeaveTest {
    private val base = OnboardingState(
        theme = OnboardingTheme.Night, modeReason = ModeReason.System, installId = "i", variant = Variant.Fr, book = Variant.Fr,
    )
    private val own = OwnBook("lib-1", "My Book", "my-book.epub", 1000L)

    /** The three ways out: Start reading, Go to my library, Skip. */
    private fun exits(s: OnboardingState) = listOf(
        starterToAdd(s, startReading = true),
        starterToAdd(s, startReading = false),
        starterToAdd(s, startReading = false),
    )

    @Test
    fun `an own book left for Frankenstein still adds Frankenstein on every exit`() {
        // Step 2: Add from your phone, then Use Frankenstein instead.
        exits(base.copy(book = Variant.Fr, ownBook = null)).forEach { assertEquals(Variant.Fr, it) }
    }

    @Test
    fun `Frankenstein picked first and an own book added after it adds nothing on every exit`() {
        exits(base.copy(book = null, ownBook = own)).forEach { assertEquals(null, it) }
    }

    @Test
    fun `no own book ever added adds Frankenstein on every exit`() {
        exits(base).forEach { assertEquals(Variant.Fr, it) }
    }

    @Test
    fun `Start reading with no book picked adds the Frankenstein the Ready step shows`() {
        val later = base.copy(book = null, ownBook = null)
        assertEquals(Variant.Fr, starterToAdd(later, startReading = true))
    }

    @Test
    fun `Go to my library and Skip with no book picked add nothing`() {
        val later = base.copy(book = null, ownBook = null)
        assertEquals(null, starterToAdd(later, startReading = false))
    }
}
