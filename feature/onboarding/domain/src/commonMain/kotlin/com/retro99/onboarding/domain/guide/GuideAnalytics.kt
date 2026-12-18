package com.retro99.onboarding.domain.guide

import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.OnboardingAnalyticsEvent

/**
 * The guide's five events (hand-off, "Analytics"). The sanitizer keeps only plain words, so ids lose their hyphens
 * (`lib-open` goes as `lib_open`), a trigger's colon becomes `_`, and `on` is `is_enabled`.
 */
object GuideAnalytics {
    private fun word(raw: String) = raw.replace('-', '_').replace(':', '_')

    fun shown(tip: Tip, trigger: String, env: GuideEnv): AnalyticsEvent = OnboardingAnalyticsEvent(
        "tip_shown",
        mapOf("tip_id" to word(tip.id), "trigger" to word(trigger), "screen" to tip.screen, "mode" to env.mode.id, "tip_platform" to env.platform.id),
    )

    fun dismissed(tip: Tip, how: DismissHow): AnalyticsEvent =
        OnboardingAnalyticsEvent("tip_dismissed", mapOf("tip_id" to word(tip.id), "tip_how" to how.id))

    fun skipped(tip: Tip): AnalyticsEvent =
        OnboardingAnalyticsEvent("tip_skipped", mapOf("tip_id" to word(tip.id), "tip_reason" to "already_did_it"))

    /** [source] is `settings` (the switch) or `hint` (Turn off tips inside a tip). */
    fun toggled(on: Boolean, source: String): AnalyticsEvent =
        OnboardingAnalyticsEvent("tips_toggled", mapOf("is_enabled" to on, "source" to source))

    fun reset(screen: String, env: GuideEnv): AnalyticsEvent =
        OnboardingAnalyticsEvent("tips_reset", mapOf("screen" to screen, "mode" to env.mode.id, "tip_platform" to env.platform.id))
}
