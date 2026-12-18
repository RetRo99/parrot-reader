package com.retro99.reader.ui.tts

import com.retro99.base.TimeLeft
import com.retro99.reader.ui.reader.preparedTimeLeftLabel

/** Which progress note a running preparation shows, in the sheet and the notification alike. */
internal enum class PreparationProgressKind {
    /** "Ready to sentence <M> of <N>", with the time left when it is known. */
    READY_TO,

    /** Started mid-chapter: "Parts <first>–<last> of <N> ready", the stretch that is really ready. */
    READY_PARTS,

    /** Nothing is ready yet, from part 1 or mid-chapter: "Starting at audio part <first> of <N>". */
    STARTING_AT,

    /** Started mid-chapter with exactly one part ready: "Ready: audio part <first> of <N>". */
    READY_PART,

    /** "Filling in the beginning · <done> of <N>": the run from here reached the end. */
    FILLING_BEGINNING,

    /** "Stopping…". */
    CANCELLING,
}

/**
 * RA-36: the one measure and wording for a running preparation. The Listen sheet's row and
 * the notification both draw this, each with its own string table, so they cannot disagree.
 */
internal data class PreparationProgressNote(
    val kind: PreparationProgressKind,
    val counts: List<Int>,
    val timeLeft: TimeLeft? = null,
    /** "Slower while reading aloud" goes beside the note (RA-37). */
    val isSlowedByReading: Boolean = false,
)

internal fun preparationProgressNote(running: TtsChapterPreparationState.Running): PreparationProgressNote = when {
    running.isCancelling -> PreparationProgressNote(PreparationProgressKind.CANCELLING, emptyList())
    // The design gives the filling note no time left: the chapter already plays from here.
    running.isFillingBeginning -> PreparationProgressNote(
        PreparationProgressKind.FILLING_BEGINNING,
        listOf(running.done, running.total),
        isSlowedByReading = running.isSlowedByReading,
    )
    else -> preparationReadyWording(running.startSentenceIndex, running.readyToIndex, running.total).copy(
        timeLeft = preparedTimeLeftLabel(running.remainingMs),
        isSlowedByReading = running.isSlowedByReading,
    )
}

/**
 * The name a preparation's voice goes by outside the voice list: "Kokoro Heart",
 * "Supertonic F3". Null for a system voice, which has no name of its own here.
 */
internal fun preparationVoiceLabel(voiceId: String?): String? {
    val (pack, voices) = when (voiceId.neuralVoicePackage()) {
        NeuralVoicePackage.KOKORO -> "Kokoro" to KOKORO_VOICES
        NeuralVoicePackage.SUPERTONIC -> "Supertonic" to SUPERTONIC_VOICES
        NeuralVoicePackage.PIPER_SL_ARTUR -> "Piper" to listOf(ARTUR_VOICE)
        NeuralVoicePackage.ENDPOINT -> return "Speech server"
        null -> return null
    }
    val name = voices.firstOrNull { voice -> voice.id == voiceId }?.name?.substringBefore('(')?.trim() ?: return pack
    return "$pack $name"
}

/**
 * QA-BUG-2471: what a running preparation honestly says is ready. From the first part it is
 * "ready up to part M" (parts 1 to M); from the middle only the stretch from the start to M
 * is ready, so that is the range named.
 */
internal fun preparationReadyWording(startSentenceIndex: Int, readyToIndex: Int, total: Int): PreparationProgressNote {
    val start = preparationStartSentence(total, startSentenceIndex)
    return when {
        // Nothing ready yet, from the first part or the middle: say where it starts.
        readyToIndex <= start -> PreparationProgressNote(PreparationProgressKind.STARTING_AT, listOf(start + 1, total))
        start == 0 -> PreparationProgressNote(PreparationProgressKind.READY_TO, listOf(readyToIndex, total))
        // One part is not a range; name it.
        readyToIndex == start + 1 -> PreparationProgressNote(PreparationProgressKind.READY_PART, listOf(start + 1, total))
        else -> PreparationProgressNote(PreparationProgressKind.READY_PARTS, listOf(start + 1, readyToIndex, total))
    }
}

/** The parts the words name as ready: from the start to the forward frontier (the bar's measure). */
internal fun preparationReadyPartCount(startSentenceIndex: Int, readyToIndex: Int, total: Int): Int =
    (readyToIndex - preparationStartSentence(total, startSentenceIndex)).coerceIn(0, total.coerceAtLeast(0))
