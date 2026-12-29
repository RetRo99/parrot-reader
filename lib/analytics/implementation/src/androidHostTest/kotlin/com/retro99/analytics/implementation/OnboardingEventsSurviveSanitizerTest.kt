package com.retro99.analytics.implementation

import com.retro99.onboarding.domain.DownloadFailure
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingEvent
import com.retro99.onboarding.domain.OnboardingEventMapper
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.PaywallPlans
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.SetupVoiceCatalog
import com.retro99.onboarding.domain.VoiceSource
import com.retro99.analytics.api.OnboardingAnalyticsEvent
import com.retro99.onboarding.domain.guide.DismissHow
import com.retro99.onboarding.domain.guide.GuideAnalytics
import com.retro99.onboarding.domain.guide.GuideEnv
import com.retro99.onboarding.domain.guide.GuideMode
import com.retro99.onboarding.domain.guide.GuidePlatform
import com.retro99.onboarding.domain.guide.GuideRegistry
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The sanitizer drops any parameter it does not list, silently. Spec 10's events go through the real mapper here
 * and must reach the providers whole (the mapper's own test cannot see the sanitizer).
 */
class OnboardingEventsSurviveSanitizerTest {
    private fun everyEvent(): List<OnboardingEvent> =
        Variant.entries.map { OnboardingEvent.Exposure(it) } +
            StepId.entries.filter { it.isMain }.flatMap { listOf(OnboardingEvent.Step(it), OnboardingEvent.Skip(it)) } +
            StepId.entries.map { OnboardingEvent.Step(it) } +
            (Variant.entries + null).flatMap { b -> Variant.entries.map { OnboardingEvent.BookChanged(b, it) } } +
            SetupVoiceCatalog.all.map { it.id }.flatMap { v ->
                listOf(OnboardingEvent.VoiceDownloadStarted(v, 38), OnboardingEvent.VoiceDownloaded(v), OnboardingEvent.VoiceSamplePlayed(v), OnboardingEvent.VoiceStillUsed7d(v)) +
                    VoiceSource.entries.map { OnboardingEvent.VoiceChosen(v, it) } +
                    DownloadFailure.entries.map { OnboardingEvent.VoiceDownloadFailed(v, it) }
            } +
            (PaywallPlans.KNOWN_IDS + "plus-annual" + "not a plan id").map { OnboardingEvent.PlanChosen(it) } +
            OnboardingTheme.entries.flatMap { t -> ModeReason.entries.map { OnboardingEvent.ModeChanged(t, it) } } +
            listOf(OnboardingEvent.Finish(), OnboardingEvent.Finish(OnboardingEvent.Finish.EXIT_SKIPPED), OnboardingEvent.Finish(OnboardingEvent.Finish.EXIT_SIGNED_IN))

    @Test
    fun everyOnboardingEventKeepsAllItsParameters() {
        everyEvent().forEach { e ->
            val sent = OnboardingEventMapper.toAnalytics(e)
            assertEquals(sent.parameters, sanitizeAnalyticsParameters(sent.parameters), "$e")
        }
    }

    @Test
    fun everyGuideEventKeepsAllItsParameters() {
        val events = mutableListOf<OnboardingAnalyticsEvent>()
        GuideMode.entries.forEach { m ->
            GuidePlatform.entries.forEach { p ->
                val env = GuideEnv(m, p)
                GuideRegistry.all.forEach { tip ->
                    (tip.on).forEach { events += GuideAnalytics.shown(tip, it, env) as OnboardingAnalyticsEvent }
                    DismissHow.entries.forEach { events += GuideAnalytics.dismissed(tip, it) as OnboardingAnalyticsEvent }
                    events += GuideAnalytics.skipped(tip) as OnboardingAnalyticsEvent
                }
                events += GuideAnalytics.reset("settings", env) as OnboardingAnalyticsEvent
            }
        }
        listOf(true, false).forEach { events += GuideAnalytics.toggled(it, "hint") as OnboardingAnalyticsEvent }
        events.forEach { e -> assertEquals(e.parameters, sanitizeAnalyticsParameters(e.parameters), e.name) }
    }
}
