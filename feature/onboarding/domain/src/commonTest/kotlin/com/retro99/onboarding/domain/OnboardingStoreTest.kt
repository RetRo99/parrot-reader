package com.retro99.onboarding.domain

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingStoreTest {
    private val prefs = InMemoryPreferences()
    private val store = OnboardingStore(prefs)
    private val night = ModeChoice(OnboardingTheme.Night, ModeReason.System)
    private var ids = 0

    private fun defaults(
        mode: ModeChoice = night,
        override: Variant? = null,
        variant: Variant = Variant.Fr,
    ) = OnboardingDefaults(mode, { "install-${++ids}" }, { variant }, override)

    private fun put(json: String) = prefs.putString(PreferencesKey.OnboardingState, json)

    @Test
    fun `a fresh install gets the spec defaults`() {
        val s = store.load(defaults())
        assertEquals(StepId.Welcome, s.stepId)
        assertEquals(emptyList(), s.seen)
        assertNull(s.returnTo)
        assertEquals(night, ModeChoice(s.theme, s.modeReason))
        assertEquals(Variant.Fr, s.book)
        assertEquals(false, s.bookChosen)
        assertEquals(VoiceId.Ava, s.voice)
        assertEquals(1.0f, s.speed)
        assertEquals(18, s.textSize)
        assertNull(s.plan)
        assertEquals(false, s.skipped)
        assertEquals(false, s.finished)
        assertEquals(emptyList(), s.tipsSeen)
        assertEquals("install-1", s.installId)
        assertEquals(Variant.Fr, s.variant)
        assertEquals(emptyMap(), s.voiceDownloads)
    }

    @Test
    fun `every field survives a round trip`() {
        val state = OnboardingState(
            stepId = StepId.Voice, seen = listOf(StepId.Welcome, StepId.Book), returnTo = StepId.Look,
            theme = OnboardingTheme.Eink, modeReason = ModeReason.User, book = null, bookChosen = true,
            voice = VoiceId.Theo, speed = 1.75f, textSize = 22, plan = "plus", skipped = true, finished = true,
            tipsSeen = listOf(StepId.Notes), installId = "abc", variant = Variant.Fr,
            voiceDownloads = mapOf(
                VoiceId.Theo to VoiceDownloadState.Downloading(1234L),
                VoiceId.Ava to VoiceDownloadState.Done,
                VoiceId.Mira to VoiceDownloadState.Failed,
            ),
        )
        store.save(state)
        assertEquals(state, OnboardingStore(prefs).load(defaults()))
    }

    @Test
    fun `a saved choice of no book is kept`() {
        val state = store.load(defaults()).copy(book = null, bookChosen = true)
        store.save(state)
        assertNull(store.load(defaults()).book)
    }

    @Test
    fun `an unchosen book follows the variant`() {
        val state = store.load(defaults()).copy(variant = Variant.Fr, book = Variant.Fr, bookChosen = false)
        store.save(state)
        assertEquals(Variant.Fr, store.load(defaults()).book)
    }

    @Test
    fun `an install id is kept across launches`() {
        val first = store.load(defaults())
        store.save(first)
        assertEquals(first.installId, store.load(defaults()).installId)
    }

    @Test
    fun `garbage text falls back to defaults`() {
        put("not json {{")
        val s = store.load(defaults())
        assertEquals(StepId.Welcome, s.stepId)
        assertEquals(night, ModeChoice(s.theme, s.modeReason))
    }

    @Test
    fun `an empty object falls back to defaults`() {
        put("{}")
        assertEquals(1.0f, store.load(defaults()).speed)
    }

    @Test
    fun `unknown values reset only their own field`() {
        put(
            """{"stepId":"nope","theme":"purple","voice":"zed","speed":"fast","textSize":-4,"returnTo":"nope",
            "variant":"xx","seen":["welcome","nope"],"voiceDownloads":{"ava":{"state":"weird","bytes":5}},
            "skipped":true,"unknownField":1}""",
        )
        val s = store.load(defaults())
        assertEquals(StepId.Welcome, s.stepId)
        assertEquals(night, ModeChoice(s.theme, s.modeReason))
        assertEquals(VoiceId.Ava, s.voice)
        assertEquals(1.0f, s.speed)
        assertEquals(14, s.textSize)
        assertNull(s.returnTo)
        assertEquals(Variant.Fr, s.variant)
        assertEquals(listOf(StepId.Welcome), s.seen)
        assertEquals(emptyMap(), s.voiceDownloads)
        assertTrue(s.skipped)
    }

    @Test
    fun `speed and text size are clamped and snapped to their steps`() {
        put("""{"speed":9.0,"textSize":19}""")
        val a = store.load(defaults())
        assertEquals(3.0f, a.speed)
        assertEquals(18, a.textSize)
        put("""{"speed":0.1,"textSize":40}""")
        val b = store.load(defaults())
        assertEquals(0.5f, b.speed)
        assertEquals(26, b.textSize)
        put("""{"speed":1.3}""")
        assertEquals(1.25f, store.load(defaults()).speed)
    }

    @Test
    fun `a saved mode wins over detection`() {
        put("""{"theme":"day","modeReason":"user"}""")
        val s = store.load(defaults(mode = ModeChoice(OnboardingTheme.Eink, ModeReason.Device)))
        assertEquals(ModeChoice(OnboardingTheme.Day, ModeReason.User), ModeChoice(s.theme, s.modeReason))
    }

    @Test
    fun `a saved theme with a bad reason counts as the user's choice`() {
        put("""{"theme":"day","modeReason":"???"}""")
        assertEquals(ModeReason.User, store.load(defaults()).modeReason)
    }

    @Test
    fun `a setup saved with another starter book comes back as Frankenstein`() {
        put("""{"variant":"pp","book":"md","bookChosen":true,"installId":"x"}""")
        val s = store.load(defaults())
        assertEquals(Variant.Fr, s.variant)
        assertEquals(Variant.Fr, s.book)
    }

    @Test
    fun `the owed starter book survives a restart`() {
        val state = store.load(defaults()).copy(finished = true, skipped = true, starterPending = true)
        store.save(state)
        assertTrue(store.load(defaults()).starterPending)
        store.save(state.copy(starterPending = false))
        assertFalse(store.load(defaults()).starterPending)
    }

    @Test
    fun `signing in from the start chooser saves setup as finished and keeps the rest`() {
        val started = store.load(defaults())
        store.save(started)
        store.markFinishedWithoutSteps(1234L)
        assertEquals(true, store.peekFinished())
        val after = store.load(defaults())
        assertEquals(1234L, after.finishedAtMs)
        assertEquals(started.installId, after.installId)
        assertEquals(started.variant, after.variant)
    }

    @Test
    fun `signing in with no saved setup still saves it as finished`() {
        store.markFinishedWithoutSteps(5L)
        assertEquals(true, store.peekFinished())
    }

    @Test
    fun `signing in after a finished setup changes nothing`() {
        store.save(store.load(defaults()).copy(finished = true, finishedAtMs = 9L))
        store.markFinishedWithoutSteps(5L)
        assertEquals(9L, store.load(defaults()).finishedAtMs)
    }
}
