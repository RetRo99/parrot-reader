package com.retro99.reader.ui.reader

/** Availability describes the page, not whether a deliberate Play can search ahead for text. */
internal class ReaderListeningStart(
    private val enableReadAloud: () -> Unit,
    private val enterListening: () -> Unit,
    private val requestPlayback: () -> Unit,
    private val nowMs: () -> Long = monotonicNowMs,
    private val earlyPlayWaitChanged: (remainingMs: Long?) -> Unit = {},
    private val openVoiceSettings: () -> Unit = {},
    // The setup starts when the reader does: this object is made with it.
    private val early: EarlyPlayPress = EarlyPlayPress(setupStartedAtMs = nowMs()),
) {
    /** The press is given up (Stop, the sheet dismissed, the book left): setup finishing later starts nothing. */
    fun cancelEarlyPlay(): Boolean {
        if (early.waitedMs(nowMs()) == null) return false
        early.clear()
        earlyPlayWaitChanged(null)
        return true
    }

    /** The voices or the availability arrived: a Play pressed before them (QA-BUG-0882) starts now. */
    fun ready(
        source: ListenSource,
        hasNarration: Boolean,
        readAloudAvailable: Boolean,
        voicesLoaded: Boolean,
        readAloudEnabled: Boolean,
        isPlaying: Boolean,
        voiceNeedsSetup: Boolean = false,
    ) {
        val now = nowMs()
        val waited = early.waitedMs(now) ?: return
        val fires = early.setUp(source, now)
        com.retro99.reader.ui.tts.TtsTrace.log("ui.earlyPlay", "waitedMs" to waited, "starts" to fires)
        if (fires) start(source, hasNarration, readAloudAvailable, voicesLoaded, readAloudEnabled, isPlaying, autoPlay = true, voiceNeedsSetup = voiceNeedsSetup)
        earlyPlayWaitChanged(null)
    }

    fun start(
        source: ListenSource,
        hasNarration: Boolean,
        readAloudAvailable: Boolean,
        voicesLoaded: Boolean,
        readAloudEnabled: Boolean,
        isPlaying: Boolean,
        autoPlay: Boolean,
        voiceNeedsSetup: Boolean = false,
    ) {
        val now = nowMs()
        if (autoPlay && early.waitedMs(now) != null) return
        when (source) {
            ListenSource.NARRATION -> if (!hasNarration) return
            ListenSource.DEVICE_VOICE -> {
                if (!readAloudAvailable && !voicesLoaded) {
                    // The dock is up before the voices are listed: keep the press for them, never drop it (QA-BUG-0882).
                    val remaining = early.remainingMs(now)
                    if (autoPlay && remaining >= 0) {
                        early.pressed(source, now)
                        earlyPlayWaitChanged(remaining)
                    }
                    return
                }
                if (voiceNeedsSetup) {
                    if (!hasNarration && !readAloudEnabled) enableReadAloud()
                    openVoiceSettings()
                    return
                }
                if (!hasNarration && !readAloudEnabled) enableReadAloud()
            }
        }
        enterListening()
        if (autoPlay && !isPlaying) requestPlayback()
    }
}

private val monotonicMark = kotlin.time.TimeSource.Monotonic.markNow()
private val monotonicNowMs: () -> Long = { monotonicMark.elapsedNow().inWholeMilliseconds }
