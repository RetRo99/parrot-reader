package com.retro99.onboarding.domain

/** [downloadIntent] is the voice whose full download the download layer starts. */
data class SkipResult(val state: OnboardingState, val events: List<OnboardingEvent>, val downloadIntent: VoiceId)

object OnboardingSkip {
    /** Not on done, and only while setup is open and the step was not opened from the summary or library. */
    fun isVisible(state: OnboardingState): Boolean =
        state.stepId.isMain && state.stepId != StepId.Done && !state.finished && state.returnTo == null

    /** Built from the current choices (spec 4). The book title is wrapped in ** for bold. */
    fun dialogBody(state: OnboardingState): String {
        val book = state.book?.let { "**${StarterBooks.of(it).title}** as your first book" }
            ?: "no book yet (add one from Books when you're ready)"
        val theme = when (state.theme) {
            OnboardingTheme.Night -> "Night"
            OnboardingTheme.Day -> "Day"
            OnboardingTheme.Eink -> "E-ink"
        }
        return "Parrot will start with $book, ${state.voice.displayName} at ${speedText(state.speed)}× " +
            "(the voice downloads in the background), $theme mode and text size ${state.textSize}. " +
            "You can change any of it later in Settings."
    }

    fun confirm(state: OnboardingState, flow: OnboardingFlow): SkipResult {
        val skipped = state.copy(skipped = true, starterPending = state.book != null)
        val viaPlan = flow.showOnSkip && flow.paywallEnabled && state.stepId != StepId.Plan
        // Skip leaves setup for the library; the paywall's Plan step, when it shows, returns there too (see OnboardingNav.leave).
        val next = if (viaPlan) OnboardingNav.go(skipped, StepId.Plan, returnTo = StepId.Home)
        else OnboardingNav.finish(skipped)
        return SkipResult(next, listOf(OnboardingEvent.Skip(state.stepId)), state.voice)
    }
}
