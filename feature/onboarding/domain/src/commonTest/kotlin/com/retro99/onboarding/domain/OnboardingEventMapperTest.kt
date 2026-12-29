package com.retro99.onboarding.domain

import com.retro99.analytics.api.OnboardingAnalyticsEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OnboardingEventMapperTest {
    private fun map(e: OnboardingEvent) = OnboardingEventMapper.toAnalytics(e) as OnboardingAnalyticsEvent

    private val all: List<OnboardingEvent> = listOf(
        OnboardingEvent.Exposure(Variant.Fr),
        OnboardingEvent.Step(StepId.Voice),
        OnboardingEvent.BookChanged(Variant.Fr, Variant.Fr),
        OnboardingEvent.BookChanged(null, Variant.Fr),
        OnboardingEvent.VoiceDownloadStarted(VoiceId.Theo, 38),
        OnboardingEvent.VoiceDownloaded(VoiceId.Theo),
        OnboardingEvent.VoiceDownloadFailed(VoiceId.Mira, DownloadFailure.Network),
        OnboardingEvent.Skip(StepId.Look),
        OnboardingEvent.PlanChosen("free"),
        OnboardingEvent.ModeChanged(OnboardingTheme.Eink, ModeReason.User),
        OnboardingEvent.Finish(),
    )

    @Test
    fun `each event gets its spec name and payload`() {
        assertEquals("onboarding_exposure", map(all[0]).name)
        assertEquals(mapOf("experiment" to "onboarding-first-book", "variant" to "fr"), map(all[0]).parameters)
        assertEquals(mapOf("step" to "voice"), map(all[1]).parameters)
        assertEquals("onboarding_book", map(all[2]).name)
        assertEquals(mapOf("book" to "fr", "variant" to "fr"), map(all[2]).parameters)
        assertEquals("onboarding_voice_download", map(all[4]).name)
        assertEquals(mapOf("voice" to "theo", "mb" to 38), map(all[4]).parameters)
        assertEquals(mapOf("voice" to "theo"), map(all[5]).parameters)
        assertEquals("onboarding_voice_download_failed", map(all[6]).name)
        assertEquals(mapOf("voice" to "mira", "reason" to "network"), map(all[6]).parameters)
        assertEquals(mapOf("from" to "look"), map(all[7]).parameters)
        assertEquals(mapOf("plan" to "free"), map(all[8]).parameters)
        assertEquals("onboarding_mode", map(all[9]).name)
        assertEquals(mapOf("theme" to "eink", "reason" to "user"), map(all[9]).parameters)
        assertEquals("onboarding_finish", map(all[10]).name)
        assertEquals(mapOf("exit" to "completed"), map(all[10]).parameters)
        assertEquals(mapOf("exit" to "skipped"), map(OnboardingEvent.Finish(OnboardingEvent.Finish.EXIT_SKIPPED)).parameters)
    }

    @Test
    fun `no book is reported as none`() {
        assertEquals("none", map(all[3]).parameters["book"])
    }

    @Test
    fun `parameters hold only ids from the closed vocabulary and numbers`() {
        val vocabulary = buildSet {
            add("onboarding-first-book"); add("none"); add("free"); add("network")
            addAll(StepId.entries.map { it.id }); addAll(Variant.entries.map { it.id })
            addAll(VoiceId.entries.map { it.id }); addAll(OnboardingTheme.entries.map { it.id })
            addAll(ModeReason.entries.map { it.id }); addAll(DownloadFailure.entries.map { it.id }); addAll(listOf("completed", "skipped", "signed_in"))
        }
        all.forEach { e ->
            map(e).parameters.forEach { (k, v) ->
                assertTrue(v is Int || (v is String && v in vocabulary), "${map(e).name}.$k = $v")
            }
        }
    }

    @Test
    fun `a plan id that is not a plain id is sent as other`() {
        assertEquals("other", map(OnboardingEvent.PlanChosen("http://192.168.1.5:8001/storyteller")).parameters["plan"])
        assertEquals("other", map(OnboardingEvent.PlanChosen("My Book.epub")).parameters["plan"])
        assertEquals("other", map(OnboardingEvent.PlanChosen("")).parameters["plan"])
        // Only the plan ids the app knows go out by name (QA-BUG-2653): anything else, plain or not, is "other".
        assertEquals("other", map(OnboardingEvent.PlanChosen("plus_2")).parameters["plan"])
        assertEquals("free", map(OnboardingEvent.PlanChosen("free")).parameters["plan"])
        assertEquals("plus", map(OnboardingEvent.PlanChosen("plus")).parameters["plan"])
    }
}
