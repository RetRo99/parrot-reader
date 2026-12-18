package com.retro99.onboarding.domain

data class StepCounter(val position: Int, val total: Int) {
    val label: String get() = "$position of $total"
}

/** The main-flow step list for the current conditions (spec 2). */
/**
 * [replay] is Settings > Help > Replay the tour: only the steps that change nothing (Book imports, Voice downloads, Plan buys).
 */
class OnboardingFlow(val paywallEnabled: Boolean, val showOnSkip: Boolean = true, val replay: Boolean = false) {
    val steps: List<StepId> = StepId.entries.filter {
        it.isMain && (it != StepId.Plan || paywallEnabled) && (!replay || it in replaySteps)
    }

    /** "3 of 5": null on tips, home and steps that are not in the flow. */
    fun counter(step: StepId): StepCounter? =
        steps.indexOf(step).takeIf { it >= 0 }?.let { StepCounter(it + 1, steps.size) }

    /** [step] itself when it applies, else the next flow step after it in the full order (done always applies). */
    fun applicableFrom(step: StepId): StepId =
        StepId.entries.filter { it.isMain && it.ordinal >= step.ordinal }.firstOrNull { it in steps } ?: StepId.Done

    fun backVisible(step: StepId): Boolean =
        step != StepId.Welcome && (step != StepId.Done || !replay) && step != StepId.Home && (step.isTip || contains(step))
    fun contains(step: StepId): Boolean = step in steps
    fun nextOf(step: StepId): StepId? = steps.indexOf(step).takeIf { it >= 0 }?.let { steps.getOrNull(it + 1) }
    fun previousOf(step: StepId): StepId? = steps.indexOf(step).takeIf { it >= 0 }?.let { steps.getOrNull(it - 1) }
}

private val replaySteps = setOf(StepId.Welcome, StepId.Look, StepId.Done)
