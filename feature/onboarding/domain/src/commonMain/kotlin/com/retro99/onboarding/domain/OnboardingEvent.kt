package com.retro99.onboarding.domain

enum class DownloadFailure(val id: String) { Network("network"), Storage("storage"), Cancelled("cancelled"), Other("other") }

/**
 * Spec 10. Every field is an enum, a step or a number: no event can carry the Storyteller address or the
 * name of a file the user added. [PlanChosen.plan] is a plan id from the paywall config.
 */
sealed interface OnboardingEvent {
    data class Exposure(val variant: Variant) : OnboardingEvent
    data class Step(val step: StepId) : OnboardingEvent
    data class BookChanged(val book: Variant?, val variant: Variant) : OnboardingEvent
    data class VoiceDownloadStarted(val voice: VoiceId, val mb: Int) : OnboardingEvent
    data class VoiceDownloaded(val voice: VoiceId) : OnboardingEvent
    data class VoiceSamplePlayed(val voice: VoiceId) : OnboardingEvent
    data class VoiceChosen(val voice: VoiceId, val source: VoiceSource) : OnboardingEvent
    data class VoiceStillUsed7d(val voice: VoiceId) : OnboardingEvent
    data class VoiceDownloadFailed(val voice: VoiceId, val reason: DownloadFailure) : OnboardingEvent
    data class Skip(val from: StepId) : OnboardingEvent
    data class PlanChosen(val plan: String) : OnboardingEvent
    data class ModeChanged(val theme: OnboardingTheme, val reason: ModeReason) : OnboardingEvent
    /** [exit]: how setup ended: `completed`, `skipped` or `signed_in`. One per setup. */
    data class Finish(val exit: String = EXIT_COMPLETED) : OnboardingEvent {
        companion object {
            const val EXIT_COMPLETED = "completed"
            const val EXIT_SKIPPED = "skipped"
            const val EXIT_SIGNED_IN = "signed_in"
        }
    }
}
