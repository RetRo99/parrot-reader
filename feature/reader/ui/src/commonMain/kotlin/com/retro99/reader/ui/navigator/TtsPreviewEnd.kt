package com.retro99.reader.ui.navigator

/** What reading does once a voice's preview is over (web: one neural model in a tab). */
internal data class AfterPreview(
    /** Reading was playing, or asked to, when the preview began or during it: it plays again. */
    val resume: Boolean,
    /** Reading went on meanwhile (a skip) without its downloaded voice: it loads that voice now. */
    val reloadReadingVoice: Boolean,
    /** The browser voice is chosen: the model the preview loaded goes. */
    val closeModel: Boolean,
)

internal fun afterPreview(
    resumeWanted: Boolean,
    isReading: Boolean,
    readingVoiceIsNeural: Boolean,
    readingVoiceOn: Boolean,
): AfterPreview = AfterPreview(
    resume = resumeWanted,
    // A resume loads the voice itself; paused reading loads it on the next play.
    reloadReadingVoice = !resumeWanted && isReading && readingVoiceIsNeural && !readingVoiceOn,
    closeModel = !readingVoiceIsNeural,
)
