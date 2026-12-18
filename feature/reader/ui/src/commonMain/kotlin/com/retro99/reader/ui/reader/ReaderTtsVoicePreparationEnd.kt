package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.isSupertonicVoice

/** How a voice preparation finished. */
internal enum class TtsVoicePreparationEnd {
    /** The pack is installed and the voice can be used. */
    Prepared,

    /** The install reported a failure of its own. */
    Failed,

    /**
     * Somebody stopped waiting: Cancel in the Voices sheet, Cancel on the download
     * notification (the holder goes `Idle`, which cancels the job), or a delete of the pack
     * being installed.
     */
    Cancelled,

    /** The pack is downloaded but the iPhone memory guard refused to load its model: not a failed download. */
    LoadRefused,

    /** The pack is downloaded but the other neural voice was in use, so its model could not load yet: neither a failed download nor low memory. */
    OtherVoiceInUse,
}

/**
 * How a finished [prepare][com.retro99.reader.ui.navigator.TtsController.prepareVoice] ended. A failed one is a failed download,
 * as everywhere (Android included), unless the iPhone memory guard says it refused to load a pack that is already on the phone.
 */
internal fun ttsVoicePreparationEnd(isPrepared: Boolean, refusal: com.retro99.reader.ui.navigator.TtsVoiceFallback?): TtsVoicePreparationEnd = when {
    isPrepared -> TtsVoicePreparationEnd.Prepared
    refusal == com.retro99.reader.ui.navigator.TtsVoiceFallback.LOW_MEMORY -> TtsVoicePreparationEnd.LoadRefused
    refusal == com.retro99.reader.ui.navigator.TtsVoiceFallback.OTHER_VOICE_IN_USE -> TtsVoicePreparationEnd.OtherVoiceInUse
    else -> TtsVoicePreparationEnd.Failed
}

/** What becomes of the Voices sheet when a preparation ends. */
internal data class TtsVoicePreparationEndDecision(
    /** The voice to select now that its pack is there. */
    val selectVoiceId: String? = null,
    /** "Selecting this once it is downloaded" goes away; it is not going to happen. */
    val clearPendingSelection: Boolean = false,
    /** The card shows a failed download, with Retry and Cancel. */
    val showFailedPackage: Boolean = false,
)

/**
 * The one decision about a pending voice selection when its download ends.
 *
 * Tapping a voice that is not downloaded queues "select it once prepared"
 * (`pendingTtsVoiceId`). Cancel in the sheet cleared that; Cancel on the download
 * notification did not, so the sheet kept a selection that would never happen, and a
 * failure left the same leftover (TTS-F19). A cancellation the user asked for is not a
 * failed download either, which is what made the card show "failed" after the user deleted
 * a pack mid-download.
 *
 * Separate from [ReaderViewModel] so it can be tested, in the pattern of [ReaderTtsSetup].
 */
internal fun resolveTtsVoicePreparationEnd(
    end: TtsVoicePreparationEnd,
    pendingVoiceId: String?,
): TtsVoicePreparationEndDecision = when (end) {
    TtsVoicePreparationEnd.Prepared ->
        TtsVoicePreparationEndDecision(selectVoiceId = pendingVoiceId)
    TtsVoicePreparationEnd.Failed ->
        TtsVoicePreparationEndDecision(clearPendingSelection = true, showFailedPackage = true)
    TtsVoicePreparationEnd.Cancelled ->
        TtsVoicePreparationEndDecision(clearPendingSelection = true)
    // The pack is installed: a voice waiting for it is selected, and the Listening sheet says why the system voice reads (the guard's fallback).
    TtsVoicePreparationEnd.LoadRefused -> TtsVoicePreparationEndDecision(selectVoiceId = pendingVoiceId)
    // The pack is there too; the sheet says the other voice was in use (the guard's state), and selecting it is the reader's own switch.
    TtsVoicePreparationEnd.OtherVoiceInUse -> TtsVoicePreparationEndDecision(selectVoiceId = pendingVoiceId)
}

/**
 * The reader's one voice-preparation job. A finished download selects its waiting voice,
 * which starts the next preparation from inside the ending one (RA-3 round 1: the card then
 * sat on "Finishing neural voice setup..." until a restart, because the ending job cleared
 * the slot after the new one had taken it).
 */
internal class TtsPreparationJobSlot {
    var job: kotlinx.coroutines.Job? = null

    /** Runs [onEnd] only if [ending] is still the slot's job. */
    inline fun endIfCurrent(ending: kotlinx.coroutines.Job?, onEnd: () -> Unit) {
        if (job !== ending) return
        // Freed first, so a preparation [onEnd] starts keeps the slot.
        job = null
        onEnd()
    }

    /**
     * RA-46: stops the job but leaves it in the slot, so its own [endIfCurrent] still runs
     * and the card leaves "preparing", as at the end of a download.
     */
    fun cancel() {
        job?.cancel()
    }
}

/**
 * The voice to save as the last Supertonic voice used on this device, or null: only a real
 * selection of a Supertonic voice, not one that waits for terms or for its pack.
 */
internal fun lastSupertonicVoiceToSave(voiceId: String?, voice: TtsVoice?, hasAcceptedTerms: Boolean): String? =
    voiceId.takeIf { voiceId.isSupertonicVoice() && hasAcceptedTerms && voice?.needsDownload != true }
