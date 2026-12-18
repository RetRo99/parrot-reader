package com.retro99.onboarding.domain

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SetupVoicesTest {
    private val both = setOf(VoiceEngine.Kokoro, VoiceEngine.Supertonic)
    private fun available(language: String? = "en") = SetupVoiceCatalog.forLanguage(language, both)
    private fun ids(voices: List<SetupVoice>) = voices.map { it.id.readerId }

    // Remote defaults.

    @Test
    fun `without a remote config the built-in Elliot and two Kokoro voices lead`() {
        val choices = assertNotNull(resolveSetupVoices(null, available()))
        assertEquals("supertonic:9", choices.recommended.id.readerId)
        assertEquals(listOf("kokoro:3", "kokoro:16"), ids(choices.shortlist))
        assertEquals("Elliot", choices.recommended.name)
    }

    @Test
    fun `a remote config replaces the recommended voice and the shortlist`() {
        val choices = assertNotNull(resolveSetupVoices(SetupVoiceConfig("supertonic:4", listOf("kokoro:7", "supertonic:5")), available()))
        assertEquals("supertonic:4", choices.recommended.id.readerId)
        assertEquals(listOf("kokoro:7", "supertonic:5"), ids(choices.shortlist))
    }

    @Test
    fun `unknown remote ids fall back to the built-in ones without a trace`() {
        val choices = assertNotNull(resolveSetupVoices(SetupVoiceConfig("nope:1", listOf("also:2", "kokoro:7")), available()))
        assertEquals("supertonic:9", choices.recommended.id.readerId)
        // The one good remote entry stays; the unknown one is filled from the built-in shortlist.
        assertEquals(listOf("kokoro:7", "kokoro:3"), ids(choices.shortlist))
    }

    @Test
    fun `a remote voice this platform or book language lacks falls back`() {
        val kokoroOnly = SetupVoiceCatalog.forLanguage("en", setOf(VoiceEngine.Kokoro))
        val choices = assertNotNull(resolveSetupVoices(SetupVoiceConfig("supertonic:3", listOf("supertonic:4", "supertonic:5")), kokoroOnly))
        assertTrue(choices.recommended.engine == VoiceEngine.Kokoro)
        assertEquals(2, choices.shortlist.size)
        assertTrue(choices.shortlist.all { it.engine == VoiceEngine.Kokoro })
        assertFalse(choices.recommended in choices.shortlist)
    }

    @Test
    fun `the shortlist never repeats the recommended voice or itself`() {
        val choices = assertNotNull(resolveSetupVoices(SetupVoiceConfig("kokoro:3", listOf("kokoro:3", "kokoro:16", "kokoro:16")), available()))
        assertEquals("kokoro:3", choices.recommended.id.readerId)
        assertEquals(2, choices.shortlist.size)
        assertEquals(choices.shortlist.size, ids(choices.shortlist).toSet().size)
        assertTrue("kokoro:3" !in ids(choices.shortlist))
    }

    @Test
    fun `no voice available gives no choices`() {
        assertEquals(null, resolveSetupVoices(null, emptyList()))
    }

    // Language filter.

    @Test
    fun `an English book lists every Kokoro and every Supertonic voice`() {
        val all = available("en-GB")
        assertEquals(28, all.count { it.engine == VoiceEngine.Kokoro })
        assertEquals(10, all.count { it.engine == VoiceEngine.Supertonic })
    }

    @Test
    fun `a German book lists Supertonic voices only`() {
        val all = available("de")
        assertTrue(all.isNotEmpty())
        assertTrue(all.all { it.engine == VoiceEngine.Supertonic })
    }

    @Test
    fun `a language no engine speaks lists nothing and Slovenian stays off`() {
        assertEquals(emptyList(), available("xx"))
        assertEquals(emptyList(), available("sl"))
    }

    @Test
    fun `an engine the platform lacks lists none of its voices`() {
        assertTrue(SetupVoiceCatalog.forLanguage("en", setOf(VoiceEngine.Supertonic)).all { it.engine == VoiceEngine.Supertonic })
    }

    // One name per voice.

    @Test
    fun `the label function drops the engine's own bracket`() {
        assertEquals("Elliot", voiceLabel("Elliot (male)"))
        assertEquals("Heart", voiceLabel("Heart (US female)"))
        assertEquals("Piper", voiceLabel("Piper"))
    }

    @Test
    fun `the detail function gives one plain line`() {
        assertEquals("US · Female", voiceDetails("Heart (US female)"))
        assertEquals("UK · Male", voiceDetails("George (UK male)"))
        assertEquals("Male", voiceDetails("Elliot (male)"))
        assertEquals(null, voiceDetails("Piper"))
    }

    @Test
    fun `every voice of both engines says accent and gender`() {
        assertEquals("US · Male", SetupVoiceCatalog.find("supertonic:9")!!.details)
        assertEquals("Elliot", SetupVoiceCatalog.find("supertonic:9")!!.name)
        assertTrue(SetupVoiceCatalog.all.all { Regex("(US|UK) · (Male|Female)").matches(it.details) })
    }

    @Test
    fun `every voice id names itself through the one function`() {
        SetupVoiceCatalog.all.forEach { v ->
            assertEquals(v.name, v.id.displayName)
            assertEquals(v.details, v.id.details)
        }
        assertEquals("Elliot", VoiceId.fromId("supertonic:9")?.displayName)
        assertEquals("Heart", VoiceId.Ava.displayName)
    }

    @Test
    fun `the three original voices keep their saved names and map to Kokoro speakers`() {
        assertEquals(VoiceId.Ava, VoiceId.fromId("ava"))
        assertEquals(VoiceId.Ava, VoiceId.fromId("kokoro:3"))
        assertEquals("kokoro:16", VoiceId.Theo.readerId)
        assertEquals("ava", VoiceId.Ava.id)
        assertEquals(VoiceId("supertonic:9"), VoiceId.fromId("supertonic:9"))
        assertEquals(null, VoiceId.fromId("supertonic:99"))
        assertEquals(null, VoiceId.fromId(null))
    }

    @Test
    fun `an analytics voice id carries no colon`() {
        SetupVoiceCatalog.all.forEach { assertFalse(it.id.analyticsId.contains(':'), it.id.id) }
        assertEquals("ava", VoiceId.Ava.analyticsId)
        assertEquals("supertonic_9", VoiceId("supertonic:9").analyticsId)
    }

    // The licence.

    private val prefs = InMemoryPreferences()
    private val defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "i" }, { Variant.Fr })
    private var accepted = false
    private val events = mutableListOf<OnboardingEvent>()
    private val m5 = VoiceId("supertonic:9")

    private fun controller() = OnboardingController(
        OnboardingStore(prefs), defaults, InMemoryOnboardingFlags(), { 40 }, { events += it },
        termsAccepted = { engine -> engine != VoiceEngine.Supertonic || accepted },
    )

    private fun termsFlow(c: OnboardingController) = VoiceChoiceFlow(c, { engine -> engine != VoiceEngine.Supertonic || accepted }, { accepted = true })

    @Test
    fun `tapping a voice only selects it for every engine and shows no terms`() {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = termsFlow(c)
        events.clear()
        flow.pick(m5, VoiceSource.Recommended)
        assertEquals(m5, c.state.value.voice)
        assertEquals(null, flow.pending)
        flow.pick(VoiceId.Mira, VoiceSource.Shortlist)
        flow.pick(m5, VoiceSource.All)
        assertEquals(null, flow.pending)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
        assertEquals(3, events.count { it is OnboardingEvent.VoiceChosen })
        assertFalse(accepted)
    }

    @Test
    fun `use on a voice that needs terms asks first and downloads nothing until they are accepted`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = termsFlow(c)
        flow.pick(m5, VoiceSource.Recommended)
        events.clear()
        assertFalse(flow.commit(m5))
        assertEquals(m5, flow.pending?.voice)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        flow.accept()
        assertTrue(accepted)
        assertEquals(null, flow.pending)
        assertEquals(m5, c.state.value.voice)
        assertTrue(VoiceDownloads.stateOf(c.state.value.voiceDownloads, m5) is VoiceDownloadState.Downloading)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceDownloadStarted(m5, 40)), events)
    }

    @Test
    fun `declining the terms at use keeps the choice downloads nothing and does not ask again`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = termsFlow(c)
        flow.pick(m5, VoiceSource.Recommended)
        assertFalse(flow.commit(m5))
        flow.decline()
        assertEquals(null, flow.pending)
        assertEquals(m5, c.state.value.voice)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertFalse(accepted)
        assertTrue(flow.commit(m5))
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
    }

    @Test
    fun `use on a voice that needs no terms starts exactly its download`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = termsFlow(c)
        flow.pick(VoiceId.Theo, VoiceSource.Shortlist)
        events.clear()
        assertTrue(flow.commit(VoiceId.Theo))
        assertEquals(setOf(VoiceId.Theo), c.state.value.voiceDownloads.keys)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceDownloadStarted(VoiceId.Theo, 40)), events)
    }

    @Test
    fun `use on a voice whose terms are already accepted does not ask again`() = runTest {
        accepted = true
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = termsFlow(c)
        flow.pick(m5, VoiceSource.Recommended)
        assertTrue(flow.commit(m5))
        assertEquals(null, flow.pending)
        assertTrue(VoiceDownloads.stateOf(c.state.value.voiceDownloads, m5) is VoiceDownloadState.Downloading)
    }

    private fun meteredFlow(c: OnboardingController) =
        VoiceChoiceFlow(c, { engine -> engine != VoiceEngine.Supertonic || accepted }, { accepted = true }, asksMobileData = { true })

    @Test
    fun `use on mobile data asks first and saves and starts nothing until the person chooses`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = meteredFlow(c)
        flow.pick(VoiceId.Theo, VoiceSource.Shortlist)
        events.clear()
        assertFalse(flow.commit(VoiceId.Theo))
        assertEquals(VoiceId.Theo, flow.mobilePending)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
    }

    @Test
    fun `Download now on the mobile data question commits the voice and starts it`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = meteredFlow(c)
        flow.pick(VoiceId.Theo, VoiceSource.Shortlist)
        flow.commit(VoiceId.Theo)
        events.clear()
        flow.downloadNow()
        assertEquals(null, flow.mobilePending)
        assertTrue(VoiceDownloads.stateOf(c.state.value.voiceDownloads, VoiceId.Theo) is VoiceDownloadState.Downloading)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceDownloadStarted(VoiceId.Theo, 40)), events)
    }

    @Test
    fun `Wait for Wi-Fi commits the voice as wanted so it downloads on Wi-Fi`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = meteredFlow(c)
        flow.pick(VoiceId.Theo, VoiceSource.Shortlist)
        flow.commit(VoiceId.Theo)
        events.clear()
        flow.waitForWifi()
        assertEquals(null, flow.mobilePending)
        assertTrue(VoiceDownloads.stateOf(c.state.value.voiceDownloads, VoiceId.Theo) is VoiceDownloadState.Downloading)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceDownloadStarted(VoiceId.Theo, 40)), events)
    }

    @Test
    fun `dismissing the mobile data question keeps the step and saves nothing`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = meteredFlow(c)
        flow.pick(VoiceId.Theo, VoiceSource.Shortlist)
        flow.commit(VoiceId.Theo)
        events.clear()
        flow.dismissMobile()
        assertEquals(null, flow.mobilePending)
        assertEquals(StepId.Voice, c.state.value.stepId)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
    }

    @Test
    fun `accepting the terms on mobile data asks the mobile question before anything starts`() = runTest {
        val c = controller().apply { start(); go(StepId.Voice) }
        val flow = meteredFlow(c)
        flow.pick(m5, VoiceSource.Recommended)
        assertFalse(flow.commit(m5))
        events.clear()
        assertFalse(flow.accept())
        assertTrue(accepted)
        assertEquals(m5, flow.mobilePending)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
    }

    @Test
    fun `a voice whose terms are unaccepted never starts a download by itself`() {
        val c = OnboardingController(
            OnboardingStore(prefs), defaults.copy(voice = m5), InMemoryOnboardingFlags(), { 40 }, { events += it },
            termsAccepted = { engine -> engine != VoiceEngine.Supertonic },
        )
        c.start()
        c.go(StepId.Voice)
        assertEquals(m5, c.state.value.voice)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted })
        c.finish()
        // It never switches to another voice on its own: the voice stays and nothing downloads.
        assertEquals(m5, c.state.value.voice)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted })
    }

    // Analytics.

    @Test
    fun `a sample and a choice become events with a voice id and a source only`() {
        val c = controller().apply { start() }
        events.clear()
        c.voiceSamplePlayed(m5)
        c.chooseVoice(VoiceId.Theo, VoiceSource.All)
        assertEquals(listOf(OnboardingEvent.VoiceSamplePlayed(m5)), events.take(1))
        val sample = OnboardingEventMapper.toAnalytics(OnboardingEvent.VoiceSamplePlayed(m5))
        assertEquals("onboarding_voice_sample_played", sample.name)
        assertEquals(mapOf<String, Any>("voice" to "supertonic_9"), sample.parameters)
        val chosen = OnboardingEventMapper.toAnalytics(OnboardingEvent.VoiceChosen(VoiceId.Theo, VoiceSource.All))
        assertEquals("onboarding_voice_chosen", chosen.name)
        assertEquals(mapOf<String, Any>("voice" to "theo", "source" to "all"), chosen.parameters)
    }

    // Seven days later.

    private val day = 24L * 60 * 60 * 1000

    private fun finished(at: Long? = 1_000L, voice: VoiceId = m5, sent: Boolean = false, skipped: Boolean = false) =
        OnboardingState(
            finished = true, skipped = skipped, theme = OnboardingTheme.Night, modeReason = ModeReason.System, book = null,
            installId = "i", variant = Variant.Fr, voice = voice, finishedAtMs = at, voiceRetentionSent = sent,
        )

    @Test
    fun `the seven day event is due only after seven days and only while the voice is still in use`() {
        val s = finished()
        assertFalse(VoiceRetention.due(s, 1_000L + 7 * day - 1, "supertonic:9"))
        assertTrue(VoiceRetention.due(s, 1_000L + 7 * day, "supertonic:9"))
        assertFalse(VoiceRetention.due(s, 1_000L + 8 * day, "kokoro:3"))
        assertFalse(VoiceRetention.due(s, 1_000L + 8 * day, null))
    }

    @Test
    fun `the seven day event is never due after it was sent or for a skipped or unfinished setup`() {
        assertFalse(VoiceRetention.due(finished(sent = true), 9 * day, "supertonic:9"))
        assertFalse(VoiceRetention.due(finished(skipped = true), 9 * day, "supertonic:9"))
        assertFalse(VoiceRetention.due(finished(at = null), 9 * day, "supertonic:9"))
        assertFalse(VoiceRetention.due(finished().copy(finished = false), 9 * day, "supertonic:9"))
    }

    @Test
    fun `the check sends the event once and marks it`() {
        val store = OnboardingStore(prefs)
        store.save(finished())
        val sent = mutableListOf<OnboardingEvent>()
        val check = VoiceRetentionCheck(store, { 1_000L + 8 * day }, { "supertonic:9" }) { sent += it }
        kotlinx.coroutines.test.runTest { check.run() }
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceStillUsed7d(m5)), sent)
        kotlinx.coroutines.test.runTest { check.run() }
        kotlinx.coroutines.test.runTest { VoiceRetentionCheck(store, { 1_000L + 9 * day }, { "supertonic:9" }) { sent += it }.run() }
        assertEquals(1, sent.size)
    }

    @Test
    fun `the check sends nothing for a voice the person has since changed`() {
        val store = OnboardingStore(prefs)
        store.save(finished())
        val sent = mutableListOf<OnboardingEvent>()
        kotlinx.coroutines.test.runTest { VoiceRetentionCheck(store, { 1_000L + 8 * day }, { "kokoro:3" }) { sent += it }.run() }
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `the finish time is saved and the new fields survive a reload`() {
        var now = 5_000L
        val c = OnboardingController(OnboardingStore(prefs), defaults, InMemoryOnboardingFlags(), { 40 }, { }, now = { now })
        c.start()
        c.chooseVoice(VoiceId.Theo, VoiceSource.Shortlist)
        c.finish()
        val reloaded = OnboardingStore(prefs).load(defaults)
        assertEquals(5_000L, reloaded.finishedAtMs)
        assertEquals(VoiceId.Theo, reloaded.voice)
        assertFalse(reloaded.voiceRetentionSent)
    }

    @Test
    fun `a saved setup from before this change loads with its voice and no finish time`() {
        prefs.putString(
            com.retro99.preferences.api.PreferencesKey.OnboardingState,
            """{"stepId":"done","finished":true,"voice":"mira","voiceDownloads":{"mira":{"state":"done"}}}""",
        )
        val s = OnboardingStore(prefs).load(defaults)
        assertEquals(VoiceId.Mira, s.voice)
        assertEquals(null, s.finishedAtMs)
        assertEquals(VoiceDownloadState.Done, VoiceDownloads.stateOf(s.voiceDownloads, VoiceId.Mira))
        assertFalse(VoiceRetention.due(s, 100 * day, "kokoro:7"))
    }

    @Test
    fun `All voices lists the recommended voice then the shortlist then the rest`() {
        val all = SetupVoiceCatalog.all
        val choices = resolveSetupVoices(null, all)!!
        val ordered = choices.inSheetOrder(all)
        assertEquals(listOf(choices.recommended) + choices.shortlist, ordered.take(3))
        assertEquals(all.size, ordered.size)
        assertEquals(all.toSet(), ordered.toSet())
    }

    @Test
    fun `a skip with unaccepted terms keeps the recommended voice and downloads nothing`() {
        val c = controller().apply { start(); chooseVoice(m5) }
        c.confirmSkip()
        assertEquals(m5, c.state.value.voice)
        assertFalse(VoiceDownloads.stateOf(c.state.value.voiceDownloads, m5) is VoiceDownloadState.Downloading)
    }
}
