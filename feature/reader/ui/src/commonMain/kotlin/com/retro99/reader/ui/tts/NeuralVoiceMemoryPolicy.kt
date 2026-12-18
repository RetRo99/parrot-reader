package com.retro99.reader.ui.tts

/** What to do with a neural model's memory; decided apart from the platform so a host test can pin it. */
class NeuralVoiceMemoryPolicy(val marginBytes: Long = DEFAULT_MARGIN_BYTES) {

    enum class LoadVerdict { LOAD, REFUSE }

    enum class PressureVerdict { KEEP, RELEASE }

    enum class Pressure { MEMORY_WARNING, BACKGROUNDED }

    /** [availableBytes] null means the platform cannot say: nothing to judge by, so the load goes ahead. */
    fun beforeLoad(availableBytes: Long?, modelNeedBytes: Long): LoadVerdict =
        if (availableBytes != null && availableBytes < modelNeedBytes + marginBytes) LoadVerdict.REFUSE else LoadVerdict.LOAD

    /** A loaded model is released under [pressure] unless it is in use ([isBusy]: reading aloud or preparing). */
    fun onPressure(pressure: Pressure, isLoaded: Boolean, isBusy: Boolean): PressureVerdict =
        // Releasing a model that is speaking would cut the audio (and the next sentence would reload it at a higher peak).
        if (isLoaded && !isBusy) PressureVerdict.RELEASE else PressureVerdict.KEEP

    companion object {
        const val DEFAULT_MARGIN_BYTES = 200L * 1024 * 1024
    }
}
