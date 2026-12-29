package com.retro99.onboarding.domain

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingControllerTest {
    private val prefs = InMemoryPreferences()
    private val flags = InMemoryOnboardingFlags()
    private val events = mutableListOf<OnboardingEvent>()
    private val defaults = OnboardingDefaults(
        ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install-1" }, { Variant.Fr },
    )

    private fun controller() = OnboardingController(OnboardingStore(prefs), defaults, flags, { 40 }, { events += it })
    private fun reloaded() = OnboardingStore(prefs).load(defaults)

    @Test
    fun `start emits exposure then the first step once`() {
        controller().start()
        assertEquals(listOf(OnboardingEvent.Exposure(Variant.Fr), OnboardingEvent.Step(StepId.Welcome)), events)
    }

    @Test
    fun `every change is saved at once`() {
        val c = controller()
        c.start()
        c.next()
        assertEquals(StepId.Book, reloaded().stepId)
        c.setSpeed(1.5f)
        assertEquals(1.5f, reloaded().speed)
        c.setTextSize(22)
        assertEquals(22, reloaded().textSize)
        c.choosePlan("free")
        assertEquals("free", reloaded().plan)
    }

    @Test
    fun `a new controller resumes where the last one stopped`() {
        controller().apply { start(); next() }
        events.clear()
        val c = controller()
        c.start()
        assertEquals(StepId.Book, c.state.value.stepId)
        assertEquals(OnboardingEvent.Step(StepId.Book), events.last())
    }

    @Test
    fun `resume follows the paywall flag as it is now`() {
        flags.paywall = PaywallConfig(enabled = true)
        controller().apply { start(); go(StepId.Plan) }
        flags.paywall = PaywallConfig(enabled = false)
        val c = controller()
        c.start()
        assertEquals(StepId.Done, c.state.value.stepId)
    }

    @Test
    fun `a step event follows each change of step only`() {
        val c = controller()
        c.start()
        events.clear()
        c.setSpeed(2.0f)
        assertEquals(emptyList(), events)
        c.next()
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.Step(StepId.Book)), events)
    }

    @Test
    fun `choosing a book emits book and marks it chosen`() {
        val c = controller()
        c.start()
        events.clear()
        c.chooseBook(null)
        assertNull(c.state.value.book)
        assertTrue(c.state.value.bookChosen)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.BookChanged(null, Variant.Fr)), events)
        assertNull(reloaded().book)
    }

    @Test
    fun `choosing a voice only selects it and starts no download`() {
        val c = controller()
        c.start()
        events.clear()
        c.chooseVoice(VoiceId.Ava)
        c.chooseVoice(VoiceId.Theo)
        assertEquals(VoiceId.Theo, c.state.value.voice)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
        assertEquals(VoiceId.Theo, reloaded().voice)
        assertEquals(emptyMap(), reloaded().voiceDownloads)
    }

    @Test
    fun `use starts exactly the chosen voices download and cancels the other`() {
        val c = controller()
        c.start()
        c.chooseVoice(VoiceId.Ava)
        c.commitVoice()
        events.clear()
        c.chooseVoice(VoiceId.Theo)
        c.commitVoice()
        assertEquals(VoiceDownloadState.Idle, c.state.value.voiceDownloads[VoiceId.Ava])
        assertEquals(VoiceDownloadState.Downloading(0), c.state.value.voiceDownloads[VoiceId.Theo])
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceDownloadStarted(VoiceId.Theo, 40)), events)
        assertEquals(VoiceDownloadState.Downloading(0), reloaded().voiceDownloads[VoiceId.Theo])
    }

    @Test
    fun `use on a failed download starts it again and on a running one changes nothing`() {
        val c = controller()
        c.start()
        c.commitVoice()
        c.downloadFailed(VoiceId.Ava, DownloadFailure.Network)
        events.clear()
        c.commitVoice()
        assertEquals(VoiceDownloadState.Downloading(0), c.state.value.voiceDownloads[VoiceId.Ava])
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.VoiceDownloadStarted(VoiceId.Ava, 40)), events)
        events.clear()
        c.commitVoice()
        assertEquals(emptyList(), events)
    }

    @Test
    fun `download progress finish and failure update state and emit`() {
        val c = controller()
        c.start()
        c.chooseVoice(VoiceId.Ava)
        c.commitVoice()
        events.clear()
        c.downloadProgress(VoiceId.Ava, 100)
        assertEquals(VoiceDownloadState.Downloading(100), c.state.value.voiceDownloads[VoiceId.Ava])
        assertEquals(emptyList(), events)
        c.downloadFinished(VoiceId.Ava)
        assertEquals(VoiceDownloadState.Done, reloaded().voiceDownloads[VoiceId.Ava])
        c.chooseVoice(VoiceId.Mira)
        c.commitVoice()
        c.downloadFailed(VoiceId.Mira, DownloadFailure.Network)
        assertEquals(VoiceDownloadState.Failed, c.state.value.voiceDownloads[VoiceId.Mira])
        assertEquals(
            listOf(
                OnboardingEvent.VoiceDownloaded(VoiceId.Ava),
                OnboardingEvent.VoiceDownloadStarted(VoiceId.Mira, 40),
                OnboardingEvent.VoiceDownloadFailed(VoiceId.Mira, DownloadFailure.Network),
            ),
            events,
        )
    }

    @Test
    fun `a failure report for a voice not downloading emits nothing`() {
        val c = controller()
        c.start()
        events.clear()
        c.downloadFailed(VoiceId.Ava, DownloadFailure.Other)
        c.downloadFinished(VoiceId.Ava)
        assertEquals(emptyList(), events)
    }

    @Test
    fun `setting the mode saves it as the user's choice and emits mode`() {
        val c = controller()
        c.start()
        events.clear()
        c.setMode(OnboardingTheme.Eink)
        assertEquals(ModeChoice(OnboardingTheme.Eink, ModeReason.User), reloaded().let { ModeChoice(it.theme, it.modeReason) })
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.ModeChanged(OnboardingTheme.Eink, ModeReason.User)), events)
    }

    @Test
    fun `confirming skip saves skipped starts the selected voice and lands on the library`() {
        val c = controller()
        c.start()
        c.chooseVoice(VoiceId.Mira)
        c.next()
        events.clear()
        c.confirmSkip()
        assertTrue(reloaded().skipped)
        assertTrue(reloaded().finished)
        assertEquals(StepId.Home, c.state.value.stepId)
        assertEquals(VoiceDownloadState.Downloading(0), c.state.value.voiceDownloads[VoiceId.Mira])
        assertEquals(OnboardingEvent.Skip(StepId.Book), events.first())
        assertEquals(OnboardingEvent.Step(StepId.Home), events.last())
    }

    @Test
    fun `skipping with the paywall on goes to plan with the library as the return target`() {
        flags.paywall = PaywallConfig(enabled = true)
        val c = controller()
        c.start()
        c.confirmSkip()
        assertEquals(StepId.Plan, c.state.value.stepId)
        assertEquals(StepId.Home, c.state.value.returnTo)
    }

    @Test
    fun `choosing a plan emits plan`() {
        val c = controller()
        c.start()
        events.clear()
        c.choosePlan("free")
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.PlanChosen("free")), events)
    }

    @Test
    fun `finish emits finish and opens the library for good`() {
        val c = controller()
        c.start()
        c.go(StepId.Done)
        events.clear()
        c.finish()
        assertEquals(
            listOf(OnboardingEvent.Finish(), OnboardingEvent.Step(StepId.Home)),
            events,
        )
        val again = controller()
        again.start()
        assertEquals(StepId.Home, again.state.value.stepId)
    }

    @Test
    fun `a fresh install keeps its install id after the first launch alone`() {
        var n = 0
        val ids = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "id-${++n}" }, { Variant.Fr })
        OnboardingController(OnboardingStore(prefs), ids, flags, { 40 }, {}).start()
        val second = OnboardingController(OnboardingStore(prefs), ids, flags, { 40 }, {})
        assertEquals("id-1", second.state.value.installId)
    }

    @Test
    fun `finish starts no download of its own`() {
        val c = controller()
        c.start()
        c.go(StepId.Done)
        events.clear()
        c.finish()
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
    }

    @Test
    fun `leaving by skip emits one finish with exit skipped`() {
        val c = controller()
        c.start()
        c.confirmSkip()
        events.clear()
        c.leftBySkip()
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.Finish(OnboardingEvent.Finish.EXIT_SKIPPED)), events)
    }

    @Test
    fun `finish does not restart a running or finished download`() {
        val c = controller()
        c.start()
        c.chooseVoice(VoiceId.Ava)
        c.commitVoice()
        c.downloadProgress(VoiceId.Ava, 50)
        c.go(StepId.Done)
        events.clear()
        c.finish()
        assertEquals(VoiceDownloadState.Downloading(50), c.state.value.voiceDownloads[VoiceId.Ava])
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.Finish(), OnboardingEvent.Step(StepId.Home)), events)
        val d = controller()
        d.commitVoice()
        d.downloadFinished(VoiceId.Ava)
        events.clear()
        d.go(StepId.Done)
        d.finish()
        assertEquals(VoiceDownloadState.Done, d.state.value.voiceDownloads[VoiceId.Ava])
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted })
    }

    @Test
    fun `reaching voice starts no download by any way in`() {
        val c = controller()
        c.start()
        c.go(StepId.Book)
        events.clear()
        c.next()
        assertEquals(StepId.Voice, c.state.value.stepId)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertEquals(listOf<OnboardingEvent>(OnboardingEvent.Step(StepId.Voice)), events)
        c.go(StepId.Welcome)
        c.go(StepId.Voice, returnTo = StepId.Done)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted }, "$events")
    }

    @Test
    fun `reaching voice again leaves a running or finished download as it is`() {
        val c = controller()
        c.start()
        c.go(StepId.Voice)
        c.commitVoice()
        c.downloadProgress(VoiceId.Ava, 70)
        c.go(StepId.Welcome)
        events.clear()
        c.next(); c.next()
        assertEquals(StepId.Voice, c.state.value.stepId)
        assertEquals(VoiceDownloadState.Downloading(70), c.state.value.voiceDownloads[VoiceId.Ava])
        c.downloadFinished(VoiceId.Ava)
        c.go(StepId.Book)
        events.clear()
        c.next()
        assertEquals(VoiceDownloadState.Done, c.state.value.voiceDownloads[VoiceId.Ava])
        assertTrue(events.none { it is OnboardingEvent.VoiceDownloadStarted })
    }

    @Test
    fun `reaching voice does not retry a failed download`() {
        val c = controller()
        c.start()
        c.go(StepId.Voice)
        c.commitVoice()
        c.downloadFailed(VoiceId.Ava, DownloadFailure.Network)
        c.go(StepId.Book)
        c.next()
        assertEquals(VoiceDownloadState.Failed, c.state.value.voiceDownloads[VoiceId.Ava])
    }

    @Test
    fun `resume onto voice starts no download`() {
        controller().apply { start(); go(StepId.Book) }
        prefs.putString(
            com.retro99.preferences.api.PreferencesKey.OnboardingState,
            prefs.getStringOrNull(com.retro99.preferences.api.PreferencesKey.OnboardingState)!!.replace("\"stepId\":\"book\"", "\"stepId\":\"voice\""),
        )
        val c = controller()
        c.start()
        assertEquals(StepId.Voice, c.state.value.stepId)
        assertEquals(emptyMap(), c.state.value.voiceDownloads)
    }

    @Test
    fun `picking the book already selected keeps bookChosen false`() {
        val c = controller()
        c.start()
        c.chooseBook(Variant.Fr)
        assertEquals(false, c.state.value.bookChosen)
        assertEquals(emptyList(), events.filterIsInstance<OnboardingEvent.BookChanged>())
        c.chooseBook(null)
        c.chooseBook(Variant.Fr)
        assertTrue(c.state.value.bookChosen)
    }

    @Test
    fun `start heals a corrupt saved value at once`() {
        for (raw in listOf("not json", "{}", """{"stepId":"book"}""", "[1]")) {
            prefs.putString(com.retro99.preferences.api.PreferencesKey.OnboardingState, raw)
            controller().start()
            assertEquals(false, OnboardingStore(prefs).peekFinished(), raw)
        }
    }

    private val own = OwnBook("book-7", "My Book", "my-book.epub", 831_488)

    @Test
    fun `an own book replaces the starter and is saved`() {
        val c = controller()
        c.start()
        c.chooseOwnBook(own)
        assertNull(c.state.value.book)
        assertEquals(own, c.state.value.ownBook)
        assertEquals(own, reloaded().ownBook)
        assertNull(reloaded().book)
    }

    @Test
    fun `choosing Frankenstein again drops the own book`() {
        val c = controller()
        c.start()
        c.chooseOwnBook(own)
        c.chooseBook(Variant.Fr)
        assertNull(c.state.value.ownBook)
        assertNull(reloaded().ownBook)
        assertEquals(Variant.Fr, reloaded().book)
    }

    @Test
    fun `finishing with an own book leaves no starter owed`() {
        val c = controller()
        c.start()
        c.chooseOwnBook(own)
        c.finish()
        assertEquals(false, c.state.value.starterPending)
        assertEquals(own, c.state.value.ownBook)
    }
}
