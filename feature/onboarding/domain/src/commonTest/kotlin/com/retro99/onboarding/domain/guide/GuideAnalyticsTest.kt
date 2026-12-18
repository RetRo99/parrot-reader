package com.retro99.onboarding.domain.guide

import com.retro99.analytics.api.OnboardingAnalyticsEvent
import kotlin.test.Test
import kotlin.test.assertEquals

class GuideAnalyticsTest {
    private val env = GuideEnv(GuideMode.Eink, GuidePlatform.Tablet)
    private val tip = GuideRegistry.byId("rd-toc")!!
    private fun OnboardingAnalyticsEvent.pair() = name to parameters

    @Test
    fun shownCarriesIdTriggerScreenModeAndPlatform() {
        assertEquals(
            "tip_shown" to mapOf("tip_id" to "rd_toc", "trigger" to "controls", "screen" to "reader", "mode" to "eink", "tip_platform" to "tablet"),
            (GuideAnalytics.shown(tip, "controls", env) as OnboardingAnalyticsEvent).pair(),
        )
        assertEquals("enter_library", (GuideAnalytics.shown(GuideRegistry.byId("lib-open")!!, "enter:library", env) as OnboardingAnalyticsEvent).parameters["trigger"])
    }

    @Test
    fun dismissedSkippedToggledAndResetShapes() {
        assertEquals("tip_dismissed" to mapOf("tip_id" to "rd_toc", "tip_how" to "did_it"), (GuideAnalytics.dismissed(tip, DismissHow.DidIt) as OnboardingAnalyticsEvent).pair())
        assertEquals("tip_skipped" to mapOf("tip_id" to "rd_toc", "tip_reason" to "already_did_it"), (GuideAnalytics.skipped(tip) as OnboardingAnalyticsEvent).pair())
        assertEquals("tips_toggled" to mapOf("is_enabled" to false, "source" to "hint"), (GuideAnalytics.toggled(false, "hint") as OnboardingAnalyticsEvent).pair())
        assertEquals("tips_reset" to mapOf("screen" to "settings", "mode" to "eink", "tip_platform" to "tablet"), (GuideAnalytics.reset("settings", env) as OnboardingAnalyticsEvent).pair())
    }
}
