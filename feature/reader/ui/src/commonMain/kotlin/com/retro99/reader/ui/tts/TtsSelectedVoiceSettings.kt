package com.retro99.reader.ui.tts

/**
 * The voice, speed and pitch in force for this book right now.
 *
 * Read aloud uses them to speak, and the prepared-audio row uses them to decide
 * whether what the cloud or the device holds was made for the settings selected
 * now. Both have to read the same three values, which is why they live here
 * rather than in three fields of the controller.
 */
internal class TtsSelectedVoiceSettings(
    private val coerceRate: (Float) -> Float = { rate -> rate },
) {

    var voiceId: String? = null
        private set

    var rate: Float = 1f
        private set

    var pitch: Float = 1f
        private set

    /**
     * Whether the user has chosen in this session. A saved-settings seed that
     * arrives after a choice would undo it, so it is refused.
     */
    private var chosenByUser = false

    fun chooseVoice(voiceId: String?) {
        chosenByUser = true
        this.voiceId = voiceId
    }

    fun chooseRate(rate: Float) {
        chosenByUser = true
        this.rate = coerceRate(rate)
    }

    fun choosePitch(pitch: Float) {
        chosenByUser = true
        this.pitch = pitch
    }

    /** The saved settings, as read back when playback starts. */
    fun applySaved(voiceId: String?, rate: Float, pitch: Float) {
        this.voiceId = voiceId
        this.rate = coerceRate(rate)
        this.pitch = pitch
    }

    /**
     * The book's saved settings, read when the reader opens. Without this the
     * prepared row compared against 1x and the system voice until something had
     * been played, so a chapter prepared at another speed was shown as ready to
     * play instantly. Returns whether the seed was taken.
     */
    fun seedFromSaved(voiceId: String?, rate: Float, pitch: Float): Boolean {
        if (chosenByUser) return false
        applySaved(voiceId = voiceId, rate = rate, pitch = pitch)
        return true
    }
}
