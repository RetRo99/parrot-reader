package com.retro99.reader.ui.reader

import com.retro99.base.TimeLeft
import com.retro99.base.timeLeftOf
import com.retro99.base.formatByteSize
import com.retro99.reader.ui.tts.PreparationProgressKind
import com.retro99.reader.ui.tts.TtsChapterPreparationFailure
import com.retro99.reader.ui.tts.preparationReadyPartCount
import com.retro99.reader.ui.tts.preparationReadyWording
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.general_cancel
import resources.translations.reader_tts_prepared_chapter_a11y_cancel
import resources.translations.reader_tts_prepared_chapter_a11y_continue
import resources.translations.reader_tts_prepared_chapter_a11y_delete
import resources.translations.reader_tts_prepared_chapter_a11y_prepare
import resources.translations.reader_tts_prepared_chapter_a11y_prepare_hours
import resources.translations.reader_tts_prepared_chapter_a11y_prepare_short
import resources.translations.reader_tts_prepared_chapter_a11y_stop_other
import resources.translations.reader_tts_prepared_chapter_a11y_prepare_rest
import resources.translations.reader_tts_prepared_chapter_a11y_prepare_again_voice
import resources.translations.reader_tts_prepared_chapter_a11y_read_live
import resources.translations.reader_tts_prepared_chapter_a11y_use_prepared
import resources.translations.reader_tts_prepared_chapter_busy_stop
import resources.translations.reader_tts_prepared_chapter_busy_stop_unknown
import resources.translations.reader_tts_prepared_chapter_busy_sub
import resources.translations.reader_tts_prepared_chapter_busy_sub_hours
import resources.translations.reader_tts_prepared_chapter_busy_sub_plain
import resources.translations.reader_tts_prepared_chapter_busy_sub_short
import resources.translations.reader_tts_prepared_chapter_busy_sub_unknown
import resources.translations.reader_tts_prepared_chapter_busy_sub_unknown_hours
import resources.translations.reader_tts_prepared_chapter_busy_sub_unknown_plain
import resources.translations.reader_tts_prepared_chapter_busy_sub_unknown_short
import resources.translations.reader_tts_prepared_chapter_busy_title
import resources.translations.reader_tts_prepared_chapter_busy_title_unknown
import resources.translations.reader_tts_prepared_chapter_cancelling_sub
import resources.translations.reader_tts_prepared_chapter_slowed_by_reading
import resources.translations.reader_tts_prepared_chapter_other_voice_move
import resources.translations.reader_tts_prepared_chapter_other_voice_sub_partly
import resources.translations.reader_tts_prepared_chapter_other_voice_sub
import resources.translations.reader_tts_prepared_chapter_other_voice_queued_title
import resources.translations.reader_tts_prepared_chapter_other_voice_title
import resources.translations.reader_tts_prepared_chapter_cancelling_title
import resources.translations.reader_tts_prepared_chapter_continue
import resources.translations.reader_tts_prepared_chapter_delete
import resources.translations.reader_tts_prepared_chapter_failed_space_sub
import resources.translations.reader_tts_prepared_chapter_failed_sub
import resources.translations.reader_tts_prepared_chapter_parts_kept
import resources.translations.reader_tts_prepared_chapter_failed_title
import resources.translations.reader_tts_prepared_chapter_from_here_filling
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready_hours
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready_plain
import resources.translations.reader_tts_prepared_chapter_from_here_part_ready_short
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_hours
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_plain
import resources.translations.reader_tts_prepared_chapter_from_here_parts_ready_short
import resources.translations.reader_tts_prepared_chapter_from_here_starting_at
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_hours
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_plain
import resources.translations.reader_tts_prepared_chapter_from_here_ready_to_short
import resources.translations.reader_tts_prepared_chapter_from_here_sub
import resources.translations.reader_tts_prepared_chapter_from_here_title
import resources.translations.reader_tts_prepared_chapter_a11y_queue_add
import resources.translations.reader_tts_prepared_chapter_a11y_queue_add_plain
import resources.translations.reader_tts_prepared_chapter_a11y_queue_remove
import resources.translations.reader_tts_prepared_chapter_a11y_queue_remove_plain
import resources.translations.reader_tts_prepared_chapter_idle_sub
import resources.translations.reader_tts_prepared_chapter_queue_add
import resources.translations.reader_tts_prepared_chapter_queue_full_sub
import resources.translations.reader_tts_prepared_chapter_queue_remove
import resources.translations.reader_tts_prepared_chapter_queue_see
import resources.translations.reader_tts_prepared_chapter_queued_sub
import resources.translations.reader_tts_prepared_chapter_queued_sub_hours
import resources.translations.reader_tts_prepared_chapter_queued_sub_no_time
import resources.translations.reader_tts_prepared_chapter_queued_sub_plain
import resources.translations.reader_tts_prepared_chapter_queued_sub_short
import resources.translations.reader_tts_prepared_chapter_queued_title_many
import resources.translations.reader_tts_prepared_chapter_queued_title_next
import resources.translations.reader_tts_prepared_chapter_queued_title_one
import resources.translations.reader_tts_prepared_chapter_idle_sub_hours
import resources.translations.reader_tts_prepared_chapter_idle_sub_plain
import resources.translations.reader_tts_prepared_chapter_idle_sub_short
import resources.translations.reader_tts_prepared_chapter_idle_title
import resources.translations.reader_tts_prepared_chapter_notifications_allow
import resources.translations.reader_tts_prepared_chapter_notifications_sub
import resources.translations.reader_tts_prepared_chapter_notifications_title
import resources.translations.reader_tts_prepared_chapter_partly_sub
import resources.translations.reader_tts_prepared_chapter_partly_title
import resources.translations.reader_tts_prepared_chapter_prepare
import resources.translations.reader_tts_prepared_chapter_preparing_sub
import resources.translations.reader_tts_prepared_chapter_preparing_sub_ios
import resources.translations.reader_tts_prepared_chapter_paused_sub_ios
import resources.translations.reader_tts_prepared_chapter_paused_title
import resources.translations.reader_tts_prepared_chapter_resuming_title
import resources.translations.reader_tts_prepared_chapter_preparing_title
import resources.translations.reader_tts_prepared_chapter_progress
import resources.translations.reader_tts_prepared_chapter_ready_sub
import resources.translations.reader_tts_prepared_chapter_auto_sub
import resources.translations.reader_tts_prepared_chapter_auto_last_night_sub
import resources.translations.reader_tts_prepared_chapter_ready_title
import resources.translations.reader_tts_prepared_chapter_slow_prepare
import resources.translations.reader_tts_prepared_chapter_slow_sub
import resources.translations.reader_tts_prepared_chapter_slow_sub_hours
import resources.translations.reader_tts_prepared_chapter_slow_sub_plain
import resources.translations.reader_tts_prepared_chapter_slow_sub_short
import resources.translations.reader_tts_prepared_chapter_slow_title
import resources.translations.reader_tts_prepared_chapter_try_again
import resources.translations.reader_tts_prepared_chapter_partly_another_title
import resources.translations.reader_tts_prepared_chapter_prepare_again_with
import resources.translations.reader_tts_prepared_chapter_prepare_rest
import resources.translations.reader_tts_prepared_chapter_read_live
import resources.translations.reader_tts_prepared_chapter_reading_live_sub
import resources.translations.reader_tts_prepared_chapter_reading_live_title
import resources.translations.reader_tts_prepared_chapter_ready_another_sub
import resources.translations.reader_tts_prepared_chapter_use_prepared
import resources.translations.reader_tts_prepared_chapter_voice_pack_download
import resources.translations.reader_tts_prepared_chapter_voice_pack_download_plain
import resources.translations.reader_tts_prepared_chapter_voice_pack_sub
import resources.translations.reader_tts_prepared_chapter_voice_pack_title
import resources.translations.reader_tts_prepared_chapter_voice_terms_review
import resources.translations.reader_tts_prepared_chapter_voice_terms_sub
import resources.translations.reader_tts_prepared_chapter_voice_terms_title

/** One thing the row's buttons can ask for. */
internal enum class PreparedChapterAction {
    PREPARE,
    PREPARE_AGAIN,
    READ_LIVE,
    USE_PREPARED,
    PREPARE_REST,
    CONTINUE,
    CANCEL,
    STOP_OTHER_CHAPTER,

    /** RA-35: "Prepare in <selected voice> instead". */
    PREPARE_IN_CHOSEN_VOICE,

    /** Join the queue, where the row would once have refused. */
    ADD_TO_QUEUE,

    /** Take this chapter out of the queue (the design's outlined Remove). */
    REMOVE_FROM_QUEUE,

    /** Open the "Chapter audio" sheet. */
    SEE_QUEUE,
    DELETE,
    RETRY,
    DOWNLOAD_VOICE,
    REVIEW_TERMS,
    ALLOW_NOTIFICATIONS,

    /** Fetch a chapter another device prepared. Only ever on request. */
    DOWNLOAD,

    /** To the cloud account screen, where the allowance and its breakdown are. */
    MANAGE_STORAGE,

    /** The upload consent: the Parrot Cloud screen's auto-backup confirmation. */
    TURN_ON_UPLOADS,

    /** The Parrot Cloud screen, where "Add new books automatically" is. */
    OPEN_CLOUD_SETTINGS,
}

/**
 * Design decision 2: Play is the only filled button on the sheet, so nothing here is
 * filled. Prepare actions are tonal, Cancel is outlined, and everything secondary is text.
 */
internal enum class PreparedChapterButtonStyle { TONAL, OUTLINED, TEXT }

/** The icon left of the title, 20 dp, as the boards draw it. */
internal enum class PreparedChapterIcon { DOWNLOAD, CLOCK, HEADPHONES, WARNING, ERROR, PAUSE }

/** How the title is coloured; the design uses colour only alongside words. */
internal enum class PreparedChapterTitleTone { NORMAL, SUCCESS, ERROR }

internal data class PreparedChapterButton(
    val action: PreparedChapterAction,
    val label: StringResource,
    val labelArgs: List<Any> = emptyList(),
    val style: PreparedChapterButtonStyle,
    val isDestructive: Boolean = false,
    /** The design's accessibility label for this button, when it has one. */
    val description: StringResource? = null,
    val descriptionArgs: List<Any> = emptyList(),
    val isEnabled: Boolean = true,
)

/**
 * The text, icon and buttons of one row state, decided outside the composable so every
 * state can be asserted in a test: this project has no Compose render-test harness.
 */
internal data class PreparedChapterRowUi(
    val icon: PreparedChapterIcon,
    val title: StringResource,
    val titleArgs: List<Any> = emptyList(),
    val titleTone: PreparedChapterTitleTone = PreparedChapterTitleTone.NORMAL,
    val sub: StringResource,
    val subArgs: List<Any> = emptyList(),
    /** Fraction for the row's own progress bar; null means no bar. */
    val progress: Float? = null,
    /** D2's paused bar: `muted-accent` instead of `accent`, because nothing is moving. */
    val isProgressMuted: Boolean = false,
    /** The line under that bar, which also carries the time left. */
    val progressNote: StringResource? = null,
    val progressNoteArgs: List<Any> = emptyList(),
    val buttons: List<PreparedChapterButton> = emptyList(),
    /**
     * Whether Parrot Cloud's one line belongs under this state. The owner's decision: the
     * ready, partly and not-prepared states only, never while anything is running.
     */
    val showsCloudLine: Boolean = false,
    /** The slow variant outlines the voice card and tints the row (design decision 3). */
    val isSlow: Boolean = false,
)

/** What the row knows beyond its own state. */
internal data class PreparedChapterRowInputs(
    val estimate: PreparedChapterEstimate? = null,
    /**
     * This chapter as the Contents names it, for the queue's accessibility labels: "Add
     * <chapter> to the preparation queue". Nothing visible uses it.
     */
    val chapterLabel: String? = null,
    /** Name of the voice selected now; the voice-missing row names it. */
    val voiceLabel: String? = null,
    /** Size of the pack the selected voice needs, when this phone knows it. */
    val voicePackBytes: Long? = null,
)

/**
 * The row states, with the design's exact copy and button styles: nothing here is filled,
 * because Play is the one filled button on the sheet.
 */
internal fun preparedChapterRowUi(
    state: PreparedChapterRowState,
    inputs: PreparedChapterRowInputs = PreparedChapterRowInputs(),
): PreparedChapterRowUi = when (state) {
    is PreparedChapterRowState.NotPrepared -> notPrepared(state, inputs)
    is PreparedChapterRowState.Preparing -> preparing(state)
    is PreparedChapterRowState.Paused -> paused(state)
    is PreparedChapterRowState.Resuming -> resuming(state)
    is PreparedChapterRowState.PreparingFromHere -> preparingFromHere(state)
    is PreparedChapterRowState.Cancelling -> cancelling(state)
    is PreparedChapterRowState.PreparingInAnotherVoice -> preparingInAnotherVoice(state)
    is PreparedChapterRowState.PreparingAnotherChapter -> anotherChapter(state)
    is PreparedChapterRowState.Queued -> queued(state, inputs)
    PreparedChapterRowState.QueueFull -> queueFull()
    is PreparedChapterRowState.Ready -> ready(state)
    is PreparedChapterRowState.ReadyAnotherVoice -> readyAnotherVoice(state, inputs)
    is PreparedChapterRowState.PartlyAnotherVoice -> partlyAnotherVoice(state, inputs)
    is PreparedChapterRowState.Partly -> partly(state)
    is PreparedChapterRowState.Failed -> failed(state)
    is PreparedChapterRowState.VoiceUnusable -> voiceUnusable(state, inputs)
    PreparedChapterRowState.NotificationsBlocked -> notificationsBlocked()
}

// --- 1 and 2: nothing prepared, quietly or loudly ---------------------------------------

private fun notPrepared(
    state: PreparedChapterRowState.NotPrepared,
    inputs: PreparedChapterRowInputs,
): PreparedChapterRowUi {
    val estimate = inputs.estimate
    val subs = if (state.isSlow) SLOW_SUBS else IDLE_SUBS
    return PreparedChapterRowUi(
        icon = if (state.isSlow) PreparedChapterIcon.CLOCK else PreparedChapterIcon.DOWNLOAD,
        title = if (state.isSlow) {
            StringRes.reader_tts_prepared_chapter_slow_title
        } else {
            StringRes.reader_tts_prepared_chapter_idle_title
        },
        sub = subs.forEstimate(estimate),
        subArgs = estimateArgs(estimate),
        buttons = listOf(
            if (state.canAddToQueue) {
                // Another chapter is preparing, so this one joins the queue instead of
                // taking it over. Tonal either way: Play is the sheet's one filled button.
                PreparedChapterButton(
                    action = PreparedChapterAction.ADD_TO_QUEUE,
                    label = StringRes.reader_tts_prepared_chapter_queue_add,
                    style = PreparedChapterButtonStyle.TONAL,
                    description = if (inputs.chapterLabel == null) {
                        StringRes.reader_tts_prepared_chapter_a11y_queue_add_plain
                    } else {
                        StringRes.reader_tts_prepared_chapter_a11y_queue_add
                    },
                    descriptionArgs = listOfNotNull(inputs.chapterLabel),
                )
            } else {
                PreparedChapterButton(
                    action = PreparedChapterAction.PREPARE,
                    label = if (state.isSlow) {
                        StringRes.reader_tts_prepared_chapter_slow_prepare
                    } else {
                        StringRes.reader_tts_prepared_chapter_prepare
                    },
                    style = PreparedChapterButtonStyle.TONAL,
                    description = prepareDescription(estimate),
                    descriptionArgs = estimateArgs(estimate),
                )
            },
        ),
        showsCloudLine = true,
        isSlow = state.isSlow,
    )
}

/** The four forms one estimate sentence takes, including the one with no estimate at all. */
private class EstimateSubs(
    val minutes: StringResource,
    val hours: StringResource,
    val short: StringResource,
    val plain: StringResource,
) {
    fun forEstimate(estimate: PreparedChapterEstimate?): StringResource = when {
        estimate == null -> plain
        else -> when (timeLeftOf(estimate.minutes)) {
            TimeLeft.UnderMinute -> short
            is TimeLeft.Minutes -> minutes
            is TimeLeft.Hours -> hours
        }
    }
}

private val IDLE_SUBS = EstimateSubs(
    minutes = StringRes.reader_tts_prepared_chapter_idle_sub,
    hours = StringRes.reader_tts_prepared_chapter_idle_sub_hours,
    short = StringRes.reader_tts_prepared_chapter_idle_sub_short,
    plain = StringRes.reader_tts_prepared_chapter_idle_sub_plain,
)

private val SLOW_SUBS = EstimateSubs(
    minutes = StringRes.reader_tts_prepared_chapter_slow_sub,
    hours = StringRes.reader_tts_prepared_chapter_slow_sub_hours,
    short = StringRes.reader_tts_prepared_chapter_slow_sub_short,
    plain = StringRes.reader_tts_prepared_chapter_slow_sub_plain,
)

private fun estimateArgs(estimate: PreparedChapterEstimate?): List<Any> {
    if (estimate == null) return emptyList()
    val size = preparedChapterEstimateSizeLabel(estimate.bytes)
    return when (val time = timeLeftOf(estimate.minutes)) {
        TimeLeft.UnderMinute -> listOf(size)
        is TimeLeft.Minutes -> listOf(time.minutes, size)
        is TimeLeft.Hours -> listOf(time.hours, time.minutes, size)
    }
}

/** "Prepare this chapter, about <time>, <size>", or nothing when there is no estimate. */
private fun prepareDescription(estimate: PreparedChapterEstimate?): StringResource = when {
    estimate == null -> StringRes.reader_tts_prepared_chapter_prepare
    else -> when (timeLeftOf(estimate.minutes)) {
        TimeLeft.UnderMinute -> StringRes.reader_tts_prepared_chapter_a11y_prepare_short
        is TimeLeft.Minutes -> StringRes.reader_tts_prepared_chapter_a11y_prepare
        is TimeLeft.Hours -> StringRes.reader_tts_prepared_chapter_a11y_prepare_hours
    }
}

// --- 3 and 4: running, and stopping ------------------------------------------------------

private fun preparing(state: PreparedChapterRowState.Preparing): PreparedChapterRowUi {
    // RA-36: the notification's measure and words, "Ready to sentence M of N".
    val (note, args) = readyToNote(state.readyToIndex, state.total, state.remainingMs)
    return PreparedChapterRowUi(
        icon = PreparedChapterIcon.DOWNLOAD,
        title = StringRes.reader_tts_prepared_chapter_preparing_title,
        sub = if (state.isSlowedByReading) {
            StringRes.reader_tts_prepared_chapter_slowed_by_reading
        } else if (state.deviceName == null) {
            StringRes.reader_tts_prepared_chapter_preparing_sub
        } else {
            StringRes.reader_tts_prepared_chapter_preparing_sub_ios
        },
        subArgs = if (state.isSlowedByReading) emptyList() else listOfNotNull(state.deviceName),
        progress = fraction(state.done, state.total),
        progressNote = note,
        progressNoteArgs = args,
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.CANCEL,
                label = StringRes.general_cancel,
                style = PreparedChapterButtonStyle.OUTLINED,
                description = StringRes.reader_tts_prepared_chapter_a11y_cancel,
            ),
        ),
    )
}

/** D2 `ios-prepare-row-paused`: grey, not an error, and Cancel stays. No time left: nothing runs. */
private fun paused(state: PreparedChapterRowState.Paused) = PreparedChapterRowUi(
    icon = PreparedChapterIcon.PAUSE,
    title = StringRes.reader_tts_prepared_chapter_paused_title,
    sub = StringRes.reader_tts_prepared_chapter_paused_sub_ios,
    subArgs = listOf(state.deviceName),
    progress = fraction(state.done, state.total),
    isProgressMuted = true,
    progressNote = StringRes.reader_tts_prepared_chapter_progress,
    progressNoteArgs = listOf(state.done, state.total),
    buttons = listOf(cancelButton()),
)

/** D2 `ios-prepare-row-resuming`: the iPhone preparing sub and a plain count until a sentence lands. */
private fun resuming(state: PreparedChapterRowState.Resuming) = PreparedChapterRowUi(
    icon = PreparedChapterIcon.DOWNLOAD,
    title = StringRes.reader_tts_prepared_chapter_resuming_title,
    sub = StringRes.reader_tts_prepared_chapter_preparing_sub_ios,
    subArgs = listOf(state.deviceName),
    progress = fraction(state.done, state.total),
    progressNote = StringRes.reader_tts_prepared_chapter_progress,
    progressNoteArgs = listOf(state.done, state.total),
    buttons = listOf(cancelButton()),
)

private fun cancelButton() = PreparedChapterButton(
    action = PreparedChapterAction.CANCEL,
    label = StringRes.general_cancel,
    style = PreparedChapterButtonStyle.OUTLINED,
    description = StringRes.reader_tts_prepared_chapter_a11y_cancel,
)

/**
 * The `prep-fromHere` board. Two bar notes in turn, as the design has it: "Ready to
 * sentence <n> of <total> · about <time> left" while the job runs to the end of the
 * chapter, then "Filling in the beginning · <done> of <total>" once it has wrapped round.
 *
 * The second note carries no time left. The design gives it none, and it is the right
 * silence: by then the chapter already plays without pauses from where the user is sitting,
 * and the work that is left is for the part behind them.
 */
private fun preparingFromHere(state: PreparedChapterRowState.PreparingFromHere): PreparedChapterRowUi {
    val (note, args) = if (state.isFillingBeginning) {
        StringRes.reader_tts_prepared_chapter_from_here_filling to listOf<Any>(state.done, state.total)
    } else {
        fromHereNote(state)
    }
    return PreparedChapterRowUi(
        icon = PreparedChapterIcon.DOWNLOAD,
        title = StringRes.reader_tts_prepared_chapter_from_here_title,
        sub = if (state.isSlowedByReading) {
            StringRes.reader_tts_prepared_chapter_slowed_by_reading
        } else {
            StringRes.reader_tts_prepared_chapter_from_here_sub
        },
        // The row's own bar is how much of the chapter is done, from the left, as the
        // board draws it. The design's left offset belongs to the *chapter* progress bar
        // at the top of the sheet, which is the one that says where in the chapter the
        // audio is; see preparedRanges.
        // QA-BUG-2471: while it runs to the end the bar fills as far as the parts the words
        // name as ready; once it wraps it is how much of the chapter is done.
        progress = if (state.isFillingBeginning) {
            fraction(state.done, state.total)
        } else {
            fraction(preparationReadyPartCount(state.startSentenceIndex, state.readyToIndex, state.total), state.total)
        },
        progressNote = note,
        progressNoteArgs = args,
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.CANCEL,
                label = StringRes.general_cancel,
                style = PreparedChapterButtonStyle.OUTLINED,
                description = StringRes.reader_tts_prepared_chapter_a11y_cancel,
            ),
        ),
    )
}

/** QA-BUG-2471: the forward note says which parts are ready, not "up to" when the run began mid-chapter. */
private fun fromHereNote(state: PreparedChapterRowState.PreparingFromHere): Pair<StringResource, List<Any>> {
    val wording = preparationReadyWording(state.startSentenceIndex, state.readyToIndex, state.total)
    val counts = wording.counts
    return when (wording.kind) {
        PreparationProgressKind.STARTING_AT ->
            StringRes.reader_tts_prepared_chapter_from_here_starting_at to counts
        PreparationProgressKind.READY_PART -> when (val left = preparedTimeLeftLabel(state.remainingMs)) {
            null -> StringRes.reader_tts_prepared_chapter_from_here_part_ready_plain to counts
            TimeLeft.UnderMinute -> StringRes.reader_tts_prepared_chapter_from_here_part_ready_short to counts
            is TimeLeft.Minutes -> StringRes.reader_tts_prepared_chapter_from_here_part_ready to counts + left.minutes
            is TimeLeft.Hours ->
                StringRes.reader_tts_prepared_chapter_from_here_part_ready_hours to counts + left.hours + left.minutes
        }
        PreparationProgressKind.READY_PARTS -> when (val left = preparedTimeLeftLabel(state.remainingMs)) {
            null -> StringRes.reader_tts_prepared_chapter_from_here_parts_ready_plain to counts
            TimeLeft.UnderMinute -> StringRes.reader_tts_prepared_chapter_from_here_parts_ready_short to counts
            is TimeLeft.Minutes -> StringRes.reader_tts_prepared_chapter_from_here_parts_ready to counts + left.minutes
            is TimeLeft.Hours ->
                StringRes.reader_tts_prepared_chapter_from_here_parts_ready_hours to counts + left.hours + left.minutes
        }
        else -> readyToNote(state.readyToIndex, state.total, state.remainingMs)
    }
}

/** The forward note's four forms, by how much is known about the time left. */
private fun readyToNote(
    readyToIndex: Int,
    total: Int,
    remainingMs: Long?,
): Pair<StringResource, List<Any>> {
    val counts = listOf<Any>(readyToIndex, total)
    return when (val left = preparedTimeLeftLabel(remainingMs)) {
        // As everywhere else in this feature: before a time is known, the count stands alone.
        null -> StringRes.reader_tts_prepared_chapter_from_here_ready_to_plain to counts
        TimeLeft.UnderMinute ->
            StringRes.reader_tts_prepared_chapter_from_here_ready_to_short to counts
        is TimeLeft.Minutes ->
            StringRes.reader_tts_prepared_chapter_from_here_ready_to to counts + left.minutes
        is TimeLeft.Hours ->
            StringRes.reader_tts_prepared_chapter_from_here_ready_to_hours to
                counts + left.hours + left.minutes
    }
}

/**
 * RA-35: the job underneath makes another voice's audio, which the selected voice will not
 * play. Its progress is not shown as this voice's; the row names that voice and offers to
 * move the work. Sentences the selected voice already has are counted as before.
 */
private fun preparingInAnotherVoice(state: PreparedChapterRowState.PreparingInAnotherVoice): PreparedChapterRowUi {
    val hasPart = state.chosenDone > 0 && state.chosenTotal > 0
    return PreparedChapterRowUi(
        icon = if (state.isQueued) PreparedChapterIcon.CLOCK else PreparedChapterIcon.DOWNLOAD,
        title = if (state.isQueued) {
            StringRes.reader_tts_prepared_chapter_other_voice_queued_title
        } else {
            StringRes.reader_tts_prepared_chapter_other_voice_title
        },
        titleArgs = listOf(state.voiceLabel),
        sub = if (hasPart) {
            StringRes.reader_tts_prepared_chapter_other_voice_sub_partly
        } else {
            StringRes.reader_tts_prepared_chapter_other_voice_sub
        },
        subArgs = if (hasPart) {
            listOf(state.voiceLabel, state.chosenVoiceLabel, state.chosenDone, state.chosenTotal)
        } else {
            listOf(state.voiceLabel, state.chosenVoiceLabel)
        },
        progress = if (hasPart) fraction(state.chosenDone, state.chosenTotal) else null,
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.PREPARE_IN_CHOSEN_VOICE,
                label = StringRes.reader_tts_prepared_chapter_other_voice_move,
                labelArgs = listOf(state.chosenVoiceLabel),
                style = PreparedChapterButtonStyle.TONAL,
            ),
        ),
    )
}

private fun cancelling(state: PreparedChapterRowState.Cancelling) = PreparedChapterRowUi(
    icon = PreparedChapterIcon.DOWNLOAD,
    title = StringRes.reader_tts_prepared_chapter_cancelling_title,
    sub = StringRes.reader_tts_prepared_chapter_cancelling_sub,
    progress = fraction(state.done, state.total),
    // The design gives this state no buttons: the press has been accepted, and a Cancel
    // that cannot be pressed is worse than none.
    buttons = emptyList(),
)

// --- 10: another chapter owns the one job -------------------------------------------------

private fun anotherChapter(state: PreparedChapterRowState.PreparingAnotherChapter): PreparedChapterRowUi {
    val number = state.chapterNumber
    val percent = if (state.total > 0) state.done * 100 / state.total else 0
    val time = preparedTimeLeftLabel(state.remainingMs)
    // The chapter's number first, where there is one, because the sentence names it twice.
    val lead = listOfNotNull<Any>(number)
    val sub = if (number == null) UNKNOWN_BUSY_SUBS else NUMBERED_BUSY_SUBS
    return PreparedChapterRowUi(
        icon = PreparedChapterIcon.DOWNLOAD,
        title = if (number == null) {
            StringRes.reader_tts_prepared_chapter_busy_title_unknown
        } else {
            StringRes.reader_tts_prepared_chapter_busy_title
        },
        titleArgs = lead,
        sub = sub.forTime(time),
        subArgs = lead + percent + timeArgs(time),
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.STOP_OTHER_CHAPTER,
                label = if (number == null) {
                    StringRes.reader_tts_prepared_chapter_busy_stop_unknown
                } else {
                    StringRes.reader_tts_prepared_chapter_busy_stop
                },
                labelArgs = lead,
                style = PreparedChapterButtonStyle.OUTLINED,
                description = if (number == null) {
                    StringRes.reader_tts_prepared_chapter_busy_stop_unknown
                } else {
                    StringRes.reader_tts_prepared_chapter_a11y_stop_other
                },
                descriptionArgs = lead,
            ),
        ),
    )
}

/** The four forms the busy sentence takes, by how much is known about the time left. */
private class BusySubs(
    val minutes: StringResource,
    val hours: StringResource,
    val short: StringResource,
    val plain: StringResource,
) {
    fun forTime(time: TimeLeft?): StringResource = when (time) {
        null -> plain
        TimeLeft.UnderMinute -> short
        is TimeLeft.Minutes -> minutes
        is TimeLeft.Hours -> hours
    }
}

private val NUMBERED_BUSY_SUBS = BusySubs(
    minutes = StringRes.reader_tts_prepared_chapter_busy_sub,
    hours = StringRes.reader_tts_prepared_chapter_busy_sub_hours,
    short = StringRes.reader_tts_prepared_chapter_busy_sub_short,
    plain = StringRes.reader_tts_prepared_chapter_busy_sub_plain,
)

private val UNKNOWN_BUSY_SUBS = BusySubs(
    minutes = StringRes.reader_tts_prepared_chapter_busy_sub_unknown,
    hours = StringRes.reader_tts_prepared_chapter_busy_sub_unknown_hours,
    short = StringRes.reader_tts_prepared_chapter_busy_sub_unknown_short,
    plain = StringRes.reader_tts_prepared_chapter_busy_sub_unknown_plain,
)

private fun timeArgs(time: TimeLeft?): List<Any> = when (time) {
    null, TimeLeft.UnderMinute -> emptyList()
    is TimeLeft.Minutes -> listOf(time.minutes)
    is TimeLeft.Hours -> listOf(time.hours, time.minutes)
}

// --- the queue: waiting its turn, and full -------------------------------------------------

/**
 * The `prep-queued` board. The title counts what is ahead and the sub says what it waits
 * for; where the queue cannot name that chapter the sub says only that it waits, because a
 * placeholder for unknown data is what design system rule 2 forbids.
 */
private fun queued(
    state: PreparedChapterRowState.Queued,
    inputs: PreparedChapterRowInputs,
): PreparedChapterRowUi {
    val (sub, subArgs) = queuedSub(state)
    return PreparedChapterRowUi(
        icon = PreparedChapterIcon.CLOCK,
        title = when {
            state.ahead <= 0 -> StringRes.reader_tts_prepared_chapter_queued_title_next
            state.ahead == 1 -> StringRes.reader_tts_prepared_chapter_queued_title_one
            else -> StringRes.reader_tts_prepared_chapter_queued_title_many
        },
        titleArgs = if (state.ahead > 1) listOf(state.ahead) else emptyList(),
        sub = sub,
        subArgs = subArgs,
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.REMOVE_FROM_QUEUE,
                label = StringRes.reader_tts_prepared_chapter_queue_remove,
                style = PreparedChapterButtonStyle.OUTLINED,
                description = if (inputs.chapterLabel == null) {
                    StringRes.reader_tts_prepared_chapter_a11y_queue_remove_plain
                } else {
                    StringRes.reader_tts_prepared_chapter_a11y_queue_remove
                },
                descriptionArgs = listOfNotNull(inputs.chapterLabel),
            ),
            seeQueueButton(),
        ),
    )
}

private fun queuedSub(state: PreparedChapterRowState.Queued): Pair<StringResource, List<Any>> {
    val number = state.aheadChapterNumber
    val book = state.aheadBookTitle
    if (number == null || book.isNullOrEmpty()) {
        return StringRes.reader_tts_prepared_chapter_queued_sub_plain to emptyList()
    }
    val lead = listOf<Any>(number, book)
    return when (val time = preparedTimeLeftLabel(state.aheadRemainingMs)) {
        null -> StringRes.reader_tts_prepared_chapter_queued_sub_no_time to lead
        TimeLeft.UnderMinute ->
            StringRes.reader_tts_prepared_chapter_queued_sub_short to lead
        is TimeLeft.Minutes ->
            StringRes.reader_tts_prepared_chapter_queued_sub to lead + time.minutes
        is TimeLeft.Hours ->
            StringRes.reader_tts_prepared_chapter_queued_sub_hours to lead + time.hours + time.minutes
    }
}

/** The design's queue-full row: one sentence and the way to fix it. */
private fun queueFull() = PreparedChapterRowUi(
    icon = PreparedChapterIcon.CLOCK,
    // The design gives this state a sentence and a button but no title of its own, so it
    // keeps the idle row's: what the user wanted to do is still prepare this chapter.
    title = StringRes.reader_tts_prepared_chapter_idle_title,
    sub = StringRes.reader_tts_prepared_chapter_queue_full_sub,
    subArgs = listOf(MAX_QUEUED_CHAPTERS),
    buttons = listOf(seeQueueButton()),
)

private fun seeQueueButton() = PreparedChapterButton(
    action = PreparedChapterAction.SEE_QUEUE,
    label = StringRes.reader_tts_prepared_chapter_queue_see,
    style = PreparedChapterButtonStyle.TEXT,
)

/** The design's bound, as the queue-full sentence says it. */
private const val MAX_QUEUED_CHAPTERS = 10

// --- 5: ready -----------------------------------------------------------------------------

private fun ready(state: PreparedChapterRowState.Ready) = PreparedChapterRowUi(
    icon = PreparedChapterIcon.HEADPHONES,
    title = StringRes.reader_tts_prepared_chapter_ready_title,
    titleTone = PreparedChapterTitleTone.SUCCESS,
    sub = when {
        state.preparedWhileCharging && state.preparedLastNight -> StringRes.reader_tts_prepared_chapter_auto_last_night_sub
        state.preparedWhileCharging -> StringRes.reader_tts_prepared_chapter_auto_sub
        else -> StringRes.reader_tts_prepared_chapter_ready_sub
    },
    subArgs = when {
        state.preparedWhileCharging && state.preparedLastNight -> listOf(formatByteSize(state.bytes))
        state.preparedWhileCharging -> emptyList()
        else -> listOf(formatByteSize(state.bytes))
    },
    buttons = listOf(deleteButton()),
    showsCloudLine = true,
)

/** The Ember destructive button, a coral outline; its label ends in an ellipsis because a confirm dialog follows (QA-BUG-2328). */
private fun deleteButton() = PreparedChapterButton(
    action = PreparedChapterAction.DELETE,
    label = StringRes.reader_tts_prepared_chapter_delete,
    style = PreparedChapterButtonStyle.OUTLINED,
    isDestructive = true,
    description = StringRes.reader_tts_prepared_chapter_a11y_delete,
)

// --- 6: complete audio from another voice --------------------------------------------------

private fun readyAnotherVoice(
    state: PreparedChapterRowState.ReadyAnotherVoice,
    inputs: PreparedChapterRowInputs,
): PreparedChapterRowUi = if (state.readLive) {
    PreparedChapterRowUi(
        icon = PreparedChapterIcon.HEADPHONES,
        title = StringRes.reader_tts_prepared_chapter_reading_live_title,
        titleArgs = listOf(inputs.voiceLabel.orEmpty()),
        sub = StringRes.reader_tts_prepared_chapter_reading_live_sub,
        subArgs = listOf(state.savedVoiceLabel),
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.USE_PREPARED,
                label = StringRes.reader_tts_prepared_chapter_use_prepared,
                style = PreparedChapterButtonStyle.TEXT,
                description = StringRes.reader_tts_prepared_chapter_a11y_use_prepared,
                descriptionArgs = listOf(state.savedVoiceLabel),
            ),
            prepareAgainButton(inputs.voiceLabel),
        ),
        showsCloudLine = true,
    )
} else {
    PreparedChapterRowUi(
        icon = PreparedChapterIcon.HEADPHONES,
        title = StringRes.reader_tts_prepared_chapter_ready_title,
        titleTone = PreparedChapterTitleTone.SUCCESS,
        sub = StringRes.reader_tts_prepared_chapter_ready_another_sub,
        subArgs = listOf(state.savedVoiceLabel, state.deviceWord),
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.READ_LIVE,
                label = StringRes.reader_tts_prepared_chapter_read_live,
                labelArgs = listOf(inputs.voiceLabel.orEmpty()),
                style = PreparedChapterButtonStyle.TEXT,
                description = StringRes.reader_tts_prepared_chapter_a11y_read_live,
                descriptionArgs = listOf(inputs.voiceLabel.orEmpty()),
            ),
            prepareAgainButton(inputs.voiceLabel),
        ),
        showsCloudLine = true,
    )
}

private fun prepareAgainButton(voiceLabel: String?) = PreparedChapterButton(
    action = PreparedChapterAction.PREPARE_AGAIN,
    label = StringRes.reader_tts_prepared_chapter_prepare_again_with,
    labelArgs = listOf(voiceLabel.orEmpty()),
    style = PreparedChapterButtonStyle.TEXT,
    description = StringRes.reader_tts_prepared_chapter_a11y_prepare_again_voice,
    descriptionArgs = listOf(voiceLabel.orEmpty()),
)

// --- 7: partly prepared ----------------------------------------------------------------------

private fun partly(state: PreparedChapterRowState.Partly) = PreparedChapterRowUi(
    icon = PreparedChapterIcon.DOWNLOAD,
    title = StringRes.reader_tts_prepared_chapter_partly_title,
    sub = StringRes.reader_tts_prepared_chapter_partly_sub,
    subArgs = listOf(state.done, state.total),
    progress = fraction(state.done, state.total),
    progressNote = StringRes.reader_tts_prepared_chapter_progress,
    progressNoteArgs = listOf(state.done, state.total),
    buttons = listOf(
        PreparedChapterButton(
            action = PreparedChapterAction.CONTINUE,
            label = StringRes.reader_tts_prepared_chapter_continue,
            style = PreparedChapterButtonStyle.TONAL,
            description = StringRes.reader_tts_prepared_chapter_a11y_continue,
        ),
        deleteButton(),
    ),
    showsCloudLine = true,
)

private fun partlyAnotherVoice(
    state: PreparedChapterRowState.PartlyAnotherVoice,
    inputs: PreparedChapterRowInputs,
) = PreparedChapterRowUi(
    icon = PreparedChapterIcon.DOWNLOAD,
    title = StringRes.reader_tts_prepared_chapter_partly_another_title,
    titleArgs = listOf(state.savedVoiceLabel),
    sub = StringRes.reader_tts_prepared_chapter_partly_sub,
    subArgs = listOf(state.done, state.total),
    progress = fraction(state.done, state.total),
    progressNote = StringRes.reader_tts_prepared_chapter_progress,
    progressNoteArgs = listOf(state.done, state.total),
    buttons = listOf(
        if (state.canContinue) {
            PreparedChapterButton(
                action = PreparedChapterAction.PREPARE_REST,
                label = StringRes.reader_tts_prepared_chapter_prepare_rest,
                labelArgs = listOf(state.savedVoiceLabel),
                style = PreparedChapterButtonStyle.TONAL,
                description = StringRes.reader_tts_prepared_chapter_a11y_prepare_rest,
                descriptionArgs = listOf(state.savedVoiceLabel),
            )
        } else {
            PreparedChapterButton(
                action = PreparedChapterAction.PREPARE_AGAIN,
                label = StringRes.reader_tts_prepared_chapter_prepare_again_with,
                labelArgs = listOf(inputs.voiceLabel.orEmpty()),
                style = PreparedChapterButtonStyle.TONAL,
                description = StringRes.reader_tts_prepared_chapter_a11y_prepare_again_voice,
                descriptionArgs = listOf(inputs.voiceLabel.orEmpty()),
            )
        },
        deleteButton(),
    ),
    showsCloudLine = true,
)

// --- 8 and 9: the two failures ----------------------------------------------------------------

private fun failed(state: PreparedChapterRowState.Failed): PreparedChapterRowUi {
    val isSpace = state.reason == TtsChapterPreparationFailure.NOT_ENOUGH_SPACE
    val speechFailure = state.speechFailure
    return PreparedChapterRowUi(
        icon = PreparedChapterIcon.ERROR,
        title = StringRes.reader_tts_prepared_chapter_failed_title,
        titleTone = PreparedChapterTitleTone.ERROR,
        sub = when {
            isSpace -> StringRes.reader_tts_prepared_chapter_failed_space_sub
            speechFailure != null -> speechFailureText(speechFailure)
            else -> StringRes.reader_tts_prepared_chapter_failed_sub
        },
        subArgs = when {
            isSpace -> listOf(preparedChapterEstimateSizeLabel(state.shortfallBytes), state.done)
            speechFailure != null -> emptyList()
            else -> listOf(state.done)
        },
        progressNote = speechFailure?.let { StringRes.reader_tts_prepared_chapter_parts_kept },
        progressNoteArgs = if (speechFailure != null) listOf(state.done) else emptyList(),
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.RETRY,
                label = StringRes.reader_tts_prepared_chapter_try_again,
                style = PreparedChapterButtonStyle.TONAL,
            ),
        ),
    )
}

// --- 11, 12 and 13: the gates before preparing can start ----------------------------------------

private fun voiceUnusable(
    state: PreparedChapterRowState.VoiceUnusable,
    inputs: PreparedChapterRowInputs,
): PreparedChapterRowUi = if (state.needsTerms) {
    PreparedChapterRowUi(
        icon = PreparedChapterIcon.WARNING,
        title = StringRes.reader_tts_prepared_chapter_voice_terms_title,
        sub = StringRes.reader_tts_prepared_chapter_voice_terms_sub,
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.REVIEW_TERMS,
                label = StringRes.reader_tts_prepared_chapter_voice_terms_review,
                style = PreparedChapterButtonStyle.TONAL,
            ),
        ),
    )
} else {
    val name = inputs.voiceLabel.orEmpty()
    val bytes = inputs.voicePackBytes
    PreparedChapterRowUi(
        icon = PreparedChapterIcon.WARNING,
        title = StringRes.reader_tts_prepared_chapter_voice_pack_title,
        sub = StringRes.reader_tts_prepared_chapter_voice_pack_sub,
        subArgs = listOf(name),
        buttons = listOf(
            PreparedChapterButton(
                action = PreparedChapterAction.DOWNLOAD_VOICE,
                // No size rather than a placeholder for one (design system rule 2).
                label = if (bytes == null) {
                    StringRes.reader_tts_prepared_chapter_voice_pack_download_plain
                } else {
                    StringRes.reader_tts_prepared_chapter_voice_pack_download
                },
                labelArgs = if (bytes == null) {
                    listOf(name)
                } else {
                    listOf(name, preparedChapterEstimateSizeLabel(bytes))
                },
                style = PreparedChapterButtonStyle.TONAL,
            ),
        ),
    )
}

private fun notificationsBlocked() = PreparedChapterRowUi(
    icon = PreparedChapterIcon.WARNING,
    title = StringRes.reader_tts_prepared_chapter_notifications_title,
    sub = StringRes.reader_tts_prepared_chapter_notifications_sub,
    buttons = listOf(
        PreparedChapterButton(
            action = PreparedChapterAction.ALLOW_NOTIFICATIONS,
            label = StringRes.reader_tts_prepared_chapter_notifications_allow,
            style = PreparedChapterButtonStyle.TONAL,
        ),
    ),
)

private fun fraction(done: Int, total: Int): Float =
    if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
