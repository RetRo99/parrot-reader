package com.retro99.onboarding.domain

import com.retro99.analytics.api.OnboardingAnalyticsEvent
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Spec 10 end to end: the controller's events reach the analytics client the way the view model wires them. */
class OnboardingAnalyticsWiringTest {
    private val analytics = RecordingAnalytics()
    private val flags = InMemoryOnboardingFlags(PaywallConfig(enabled = true))
    private val defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "i" }, { Variant.Fr })
    private val controller = OnboardingController(
        OnboardingStore(InMemoryPreferences()), defaults, flags, { 38 },
        { analytics.logEvent(OnboardingEventMapper.toAnalytics(it)) },
    )
    private val sent get() = analytics.events.filterIsInstance<OnboardingAnalyticsEvent>()
    private fun named(name: String) = sent.filter { it.name == "onboarding_$name" }

    private fun runEverything() {
        controller.start()
        controller.chooseBook(null)
        controller.setMode(OnboardingTheme.Eink)
        controller.chooseVoice(VoiceId.Theo)
        controller.commitVoice()
        controller.downloadFailed(VoiceId.Theo, DownloadFailure.Network)
        controller.chooseVoice(VoiceId.Mira)
        controller.commitVoice()
        controller.downloadFinished(VoiceId.Mira)
        controller.choosePlan("plus")
        controller.confirmSkip()
        controller.finish()
    }

    @Test
    fun `every spec 10 event reaches analytics`() {
        runEverything()
        listOf("exposure", "step", "book", "voice_download", "voice_downloaded", "voice_download_failed", "skip", "plan", "mode", "finish")
            .forEach { assertTrue(named(it).isNotEmpty(), it) }
    }

    @Test
    fun `payloads match the spec`() {
        runEverything()
        assertEquals(mapOf("experiment" to "onboarding-first-book", "variant" to "fr"), named("exposure").single().parameters)
        assertEquals(mapOf("book" to "none", "variant" to "fr"), named("book").single().parameters)
        assertEquals(mapOf("theme" to "eink", "reason" to "user"), named("mode").single().parameters)
        assertEquals(mapOf("voice" to "theo", "reason" to "network"), named("voice_download_failed").single().parameters)
        assertEquals(mapOf("plan" to "plus"), named("plan").single().parameters)
        assertEquals(mapOf("from" to "welcome"), named("skip").single().parameters)
        assertEquals(mapOf("exit" to "completed"), named("finish").single().parameters)
    }

    @Test
    fun `no event carries an address or a file name`() {
        runEverything()
        val values = sent.flatMap { it.parameters.values }.map { it.toString() }
        assertTrue(values.none { it.contains("://") || it.contains('.') || it.contains('/') }, values.toString())
        assertFalse(sent.any { e -> e.parameters.keys.any { it in setOf("address", "url", "file", "name", "server") } })
    }

    @Test
    fun `every param value is a closed id or a number`() {
        runEverything()
        sent.flatMap { it.parameters.values }.forEach { assertTrue(it is Int || (it is String && Regex("[a-z0-9_-]{1,32}").matches(it)), it.toString()) }
    }
}
