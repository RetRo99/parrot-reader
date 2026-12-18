package com.retro99.onboarding.domain

/** Pure navigation reducers (spec 3). The id is the identity; returnTo is a step id. */
object OnboardingNav {
    /** Opening a step from the summary or library sets [returnTo]; a plain go clears it. */
    fun go(state: OnboardingState, id: StepId, returnTo: StepId? = null): OnboardingState =
        state.copy(
            stepId = id,
            returnTo = returnTo,
            seen = if (id.isMain && id !in state.seen) state.seen + id else state.seen,
        )

    fun next(state: OnboardingState, flow: OnboardingFlow): OnboardingState =
        leave(state) ?: flow.nextOf(state.stepId)?.let { go(state, it) } ?: state

    fun back(state: OnboardingState, flow: OnboardingFlow): OnboardingState =
        leave(state) ?: if (!flow.backVisible(state.stepId)) state
        else flow.previousOf(state.stepId)?.let { go(state, it) } ?: state

    /** "Open my library": the setup is over, and the chosen starter book is owed until it is in the library. */
    fun finish(state: OnboardingState): OnboardingState =
        state.copy(finished = true, stepId = StepId.Home, returnTo = null, starterPending = state.book != null)

    fun markTipSeen(state: OnboardingState, tip: StepId): OnboardingState =
        if (tip in state.tipsSeen) state else state.copy(tipsSeen = state.tipsSeen + tip)

    /**
     * On launch: a finished setup opens the library; a saved step that no longer applies (the paywall was switched
     * off) moves to the next step that does.
     */
    fun resume(state: OnboardingState, flow: OnboardingFlow): OnboardingState {
        if (state.finished) return state.copy(stepId = StepId.Home, returnTo = null)
        // A tip saved as the current step is from before tips left setup: the setup was over but for the summary.
        val step = when {
            state.stepId.isMain -> flow.applicableFrom(state.stepId)
            state.stepId.isTip -> StepId.Done
            else -> StepId.Welcome
        }
        val target = state.returnTo?.let { if (it.isMain) flow.applicableFrom(it) else it }
        return state.copy(stepId = step, returnTo = target)
    }

    /** A tip goes home; a step opened from elsewhere goes back there. The target is cleared once used. */
    private fun leave(state: OnboardingState): OnboardingState? = when {
        state.skipped && state.stepId == StepId.Plan && state.returnTo == StepId.Home -> finish(state) // Plan after a skip: setup ends in the library
        state.stepId.isTip -> go(state, StepId.Home)
        state.returnTo != null -> go(state, state.returnTo)
        else -> null
    }
}
