package com.retro99.onboarding.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Holds the state: every change goes through a pure reducer, is saved, and emits its events.
 * [voiceSizeMb] reads the real size from the voice manifest (the spec's sizes are placeholders).
 * Not thread-safe: call it from one thread (the UI's).
 */
class OnboardingController(
    private val store: OnboardingStore,
    private val defaults: OnboardingDefaults,
    private val flags: OnboardingFlags,
    private val voiceSizeMb: (VoiceId) -> Int,
    private val emit: (OnboardingEvent) -> Unit,
    private val replay: Boolean = false,
    /** Whether the person has accepted this engine's terms; a voice without them never downloads by itself. */
    private val termsAccepted: (VoiceEngine) -> Boolean = { true },
    private val now: () -> Long = { 0L },
) {
    private val _state = MutableStateFlow(
        store.load(OnboardingDefaults(defaults.detectedMode, defaults.newInstallId, defaults.variantFor, flags.variantOverride() ?: defaults.variantOverride, defaults.voice)),
    )
    val state: StateFlow<OnboardingState> get() = _state

    /** Built from the flags each time, so a switched-off paywall applies at once. */
    val flow: OnboardingFlow
        get() = flags.paywall().let { OnboardingFlow(it.enabled, it.showOnSkip, replay) }

    /** Opening onboarding: resume, then exposure and the first step. Call once per launch. */
    fun start() {
        val resumed = OnboardingNav.resume(_state.value, flow)
        store.save(resumed) // a fresh install must keep its generated install id (and so its variant)
        apply(resumed, listOf(OnboardingEvent.Exposure(resumed.variant)), stepChangedFrom = null)
    }

    fun go(id: StepId, returnTo: StepId? = null) = move(OnboardingNav.go(_state.value, id, returnTo))
    fun next() = move(OnboardingNav.next(_state.value, flow))
    fun back() = move(OnboardingNav.back(_state.value, flow))

    fun finish() {
        apply(OnboardingNav.finish(_state.value).copy(finishedAtMs = now()), listOf(OnboardingEvent.Finish()))
    }

    /** Skip already saved the finished setup; the person has now left it, so the one finish event goes out. */
    fun leftBySkip() = apply(_state.value, listOf(OnboardingEvent.Finish(OnboardingEvent.Finish.EXIT_SKIPPED)))

    /** A source was picked on the book step: its screen opens over setup, which is not touched (no book change, no finish, no voice download). */
    fun pickSource(source: SetupSource) = Unit

    private fun move(new: OnboardingState) = apply(new)

    /** The skip's starter book went in (or could not): it is no longer owed. */
    fun starterSettled() = apply(_state.value.copy(starterPending = false), emptyList())

    fun confirmSkip() {
        val result = OnboardingSkip.confirm(_state.value, flow)
        val started = startDownload(result.state, result.downloadIntent)
        apply(started.first, result.events + started.second)
    }

    fun chooseBook(book: Variant?) {
        val s = _state.value
        val events = if (book != s.book) listOf(OnboardingEvent.BookChanged(book, s.variant)) else emptyList()
        apply(s.copy(book = book, bookChosen = s.bookChosen || book != s.book, ownBook = null), events)
    }

    /** A file was added on the book step: it is the book (no starter), and the Ready step shows it. */
    fun chooseOwnBook(book: OwnBook) {
        val s = _state.value
        val events = if (s.book != null) listOf(OnboardingEvent.BookChanged(null, s.variant)) else emptyList()
        apply(s.copy(book = null, bookChosen = true, ownBook = book), events)
    }

    /** Picking a voice only selects it (and plays its sample): nothing downloads until [commitVoice]. [source] set: an event for the person's pick. */
    fun chooseVoice(voice: VoiceId, source: VoiceSource? = null) =
        apply(_state.value.copy(voice = voice), listOfNotNull(source?.let { OnboardingEvent.VoiceChosen(voice, it) }))

    /** "Use <voice>": the selected voice's pack download starts (spec 8); a running or finished one is left alone, a failed one starts again. */
    fun commitVoice() {
        val (s, started) = startDownload(_state.value, _state.value.voice)
        apply(s, started)
    }

    fun voiceSamplePlayed(voice: VoiceId) = apply(_state.value, listOf(OnboardingEvent.VoiceSamplePlayed(voice)))

    fun setMode(theme: OnboardingTheme) {
        val s = _state.value
        val events = if (s.theme != theme || s.modeReason != ModeReason.User) listOf(OnboardingEvent.ModeChanged(theme, ModeReason.User)) else emptyList()
        apply(s.copy(theme = theme, modeReason = ModeReason.User), events)
    }

    fun setSpeed(speed: Float) = apply(_state.value.copy(speed = snapSpeed(speed)))
    fun setTextSize(size: Int) = apply(_state.value.copy(textSize = snapTextSize(size)))
    fun choosePlan(plan: String) = apply(_state.value.copy(plan = plan), listOf(OnboardingEvent.PlanChosen(plan)))
    fun markTipSeen(tip: StepId) = apply(OnboardingNav.markTipSeen(_state.value, tip))

    fun downloadProgress(voice: VoiceId, bytes: Long) {
        val s = _state.value
        apply(s.copy(voiceDownloads = VoiceDownloads.progress(s.voiceDownloads, voice, bytes)))
    }

    fun downloadFinished(voice: VoiceId) = endDownload(voice, VoiceDownloads::complete, OnboardingEvent.VoiceDownloaded(voice))

    fun downloadFailed(voice: VoiceId, reason: DownloadFailure) =
        endDownload(voice, VoiceDownloads::fail, OnboardingEvent.VoiceDownloadFailed(voice, reason))

    private fun endDownload(
        voice: VoiceId,
        transition: (Map<VoiceId, VoiceDownloadState>, VoiceId) -> Map<VoiceId, VoiceDownloadState>,
        event: OnboardingEvent,
    ) {
        val s = _state.value
        val running = VoiceDownloads.stateOf(s.voiceDownloads, voice) is VoiceDownloadState.Downloading
        apply(s.copy(voiceDownloads = transition(s.voiceDownloads, voice)), if (running) listOf(event) else emptyList())
    }

    /** The state with [voice]'s download started, and the event when this call really started one. */
    private fun startDownload(s: OnboardingState, voice: VoiceId): Pair<OnboardingState, List<OnboardingEvent>> {
        if (!termsAccepted(voice.engine)) return s to emptyList()
        val before = VoiceDownloads.stateOf(s.voiceDownloads, voice)
        val downloads = VoiceDownloads.start(s.voiceDownloads, voice)
        val started = before !is VoiceDownloadState.Downloading && VoiceDownloads.stateOf(downloads, voice) is VoiceDownloadState.Downloading
        return s.copy(voiceDownloads = downloads) to
            if (started) listOf(OnboardingEvent.VoiceDownloadStarted(voice, voiceSizeMb(voice))) else emptyList()
    }

    private fun apply(new: OnboardingState, events: List<OnboardingEvent> = emptyList(), stepChangedFrom: StepId? = _state.value.stepId) {
        if (new != _state.value) store.save(new)
        _state.value = new
        events.forEach(emit)
        if (new.stepId != stepChangedFrom) emit(OnboardingEvent.Step(new.stepId))
    }
}
