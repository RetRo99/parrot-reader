package com.retro99.onboarding.domain

import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.OnboardingAnalyticsEvent

/** The one place onboarding events become [AnalyticsEvent]s. Only ids and numbers go out. */
object OnboardingEventMapper {
    fun toAnalytics(event: OnboardingEvent): AnalyticsEvent = when (event) {
        is OnboardingEvent.Exposure -> e("exposure", "experiment" to Variant.EXPERIMENT, "variant" to event.variant.id)
        is OnboardingEvent.Step -> e("step", "step" to event.step.id)
        is OnboardingEvent.BookChanged -> e("book", "book" to (event.book?.id ?: "none"), "variant" to event.variant.id)
        is OnboardingEvent.VoiceDownloadStarted -> e("voice_download", "voice" to event.voice.analyticsId, "mb" to event.mb)
        is OnboardingEvent.VoiceDownloaded -> e("voice_downloaded", "voice" to event.voice.analyticsId)
        is OnboardingEvent.VoiceDownloadFailed ->
            e("voice_download_failed", "voice" to event.voice.analyticsId, "reason" to event.reason.id)
        is OnboardingEvent.VoiceSamplePlayed -> e("voice_sample_played", "voice" to event.voice.analyticsId)
        is OnboardingEvent.VoiceChosen -> e("voice_chosen", "voice" to event.voice.analyticsId, "source" to event.source.id)
        is OnboardingEvent.VoiceStillUsed7d -> e("voice_still_used_7d", "voice" to event.voice.analyticsId)
        is OnboardingEvent.Skip -> e("skip", "from" to event.from.id)
        is OnboardingEvent.PlanChosen -> e("plan", "plan" to (event.plan.takeIf { it in PaywallPlans.KNOWN_IDS } ?: "other"))
        is OnboardingEvent.ModeChanged -> e("mode", "theme" to event.theme.id, "reason" to event.reason.id)
        is OnboardingEvent.Finish -> e("finish", "exit" to event.exit)
    }

    private fun e(name: String, vararg params: Pair<String, Any>) =
        OnboardingAnalyticsEvent("onboarding_$name", mapOf(*params))
}
