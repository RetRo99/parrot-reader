package com.retro99.reader.ui.reader

import com.retro99.base.TimeLeft
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.ui.graphics.vector.ImageVector
import com.retro99.reader.ui.tts.PreparationPause
import com.retro99.reader.ui.tts.sameBook
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparationJob
import com.retro99.reader.ui.tts.TtsPreparationJobOrigin
import com.retro99.reader.ui.tts.TtsPreparationJobStatus
import com.retro99.translations.StringRes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import org.jetbrains.compose.resources.StringResource
import resources.translations.reader_tts_device_word_phone
import resources.translations.reader_tts_device_word_tablet
import resources.translations.reader_tts_queue_a11y_status_another_device
import resources.translations.reader_tts_queue_a11y_status_other_device
import resources.translations.reader_tts_queue_from_cloud
import resources.translations.reader_tts_queue_intro
import resources.translations.reader_tts_queue_intro_ios
import resources.translations.reader_tts_queue_paused_note_ios
import resources.translations.reader_tts_queue_row_paused
import resources.translations.reader_tts_queue_now_preparing_while_charging
import resources.translations.reader_tts_queue_now_progress
import resources.translations.reader_tts_queue_now_progress_hours
import resources.translations.reader_tts_queue_now_progress_plain
import resources.translations.reader_tts_queue_now_progress_short
import resources.translations.reader_tts_queue_row_another_device
import resources.translations.reader_tts_queue_row_book
import resources.translations.reader_tts_queue_row_other_device
import resources.translations.reader_tts_queue_row_from_part
import resources.translations.reader_tts_queue_row_from_sentence
import resources.translations.reader_tts_queue_stopped_automatic
import resources.translations.reader_tts_queue_row_waits_for_charging

/**
 * What the "Chapter audio" sheet says (the `prep-queue` board): a **Now** section for the
 * chapter being prepared and an **Up next** list of the ones waiting, or the empty state.
 *
 * Decided outside the composable so every section is a test rather than something found on
 * a phone, which is the shape the chapter-audio row already has.
 *
 * Chapters prepared while charging have their own section, **While charging**; the one a
 * slice is working on is **Now**, as a chapter asked for by hand is.
 */

/** One chapter in the queue, as the sheet needs it. */
data class ChapterAudioQueueEntry(
    val jobId: String,
    /** The chapter this job is for, so the sheet can match it against what is preparing. */
    val chapterHref: String,
    /** Null when the book's contents cannot name the chapter. */
    val chapterTitle: String?,
    val bookTitle: String?,
    val startSentenceIndex: Int,
    val isRunning: Boolean,
    val isAutomatic: Boolean = false,
    val isDownloadingFromCloud: Boolean = false,
    /** Where an automatic chapter had got to, kept while it waits for its next slice. */
    val pausedProgress: ChapterAudioQueueProgress? = null,
    /** The queue spans every book, and two books can have a file of the same name. */
    val bookId: String? = null,
    /** Another of the person's devices holds this chapter's claim and is preparing it. */
    val isHeld: Boolean = false,
    /** The holder's "phone" or "tablet"; null when it is not known which. */
    val heldDeviceKind: String? = null,
)

/** How far the chapter being prepared has got; null before it has claimed anything. */
data class ChapterAudioQueueProgress(
    val done: Int,
    val total: Int,
    val remainingMs: Long?,
)

internal data class ChapterAudioQueueNow(
    val jobId: String,
    val chapterTitle: String?,
    val bookTitle: String?,
    val done: Int,
    val total: Int,
    val progress: Float,
    val note: StringResource,
    val noteArgs: List<Any>,
    val isDownloadingFromCloud: Boolean = false,
    val isAutomatic: Boolean = false,
    /** The line under the chapter; null when there is no book to name. */
    val sub: StringResource? = null,
    val subArgs: List<Any> = emptyList(),
    /**
     * What the sheet confirms after Stop. Only an automatic chapter has one: its Stop also
     * keeps automatic picks from choosing it again, which nothing on screen would show.
     */
    val stoppedMessage: StringResource? = null,
    /** D2: iOS stopped this run for now; muted bar, plain count and [pausedNote]. Stop stays. */
    val isPaused: Boolean = false,
    val pausedNote: StringResource? = null,
    val pausedNoteArgs: List<Any> = emptyList(),
)

internal data class ChapterAudioQueueRow(
    val jobId: String,
    val chapterTitle: String?,
    /** Kept apart from [sub] for the design's accessibility label "<chapter>, <book>, <status>". */
    val bookTitle: String?,
    /** "<book>", or "<book> · from sentence <n>"; null when there is nothing to say. */
    val sub: StringResource?,
    val subArgs: List<Any> = emptyList(),
    val waitsForCharging: Boolean = false,
    /** Set when another device is preparing this chapter: a row of its own, with no ×. */
    val held: ChapterAudioQueueHeld? = null,
) {
    /** Removing a held chapter here would not stop the other phone, so it has no remove action. */
    val canRemove: Boolean get() = held == null
}

/** What a held row shows in place of the waiting row's ×, and its accessibility status. */
internal data class ChapterAudioQueueHeld(
    /** "being prepared on your other <device>", or "… on another device". */
    val a11yStatus: StringResource,
    /** The device word as a [StringResource], or nothing for "another device". */
    val a11yStatusArgs: List<Any>,
    val icon: ImageVector = Icons.Default.CloudSync,
)

internal data class ChapterAudioQueueUi(
    val now: ChapterAudioQueueNow?,
    val upNext: List<ChapterAudioQueueRow>,
    val whileCharging: List<ChapterAudioQueueRow> = emptyList(),
    /** Android's intro, or D2's iPhone one naming the device. */
    val intro: StringResource = StringRes.reader_tts_queue_intro,
    val introArgs: List<Any> = emptyList(),
) {
    val isEmpty: Boolean get() = now == null && upNext.isEmpty() && whileCharging.isEmpty()
}

/** What the Settings row says: "<n> preparing · <m> waiting". */
internal data class ChapterAudioQueueSummary(val preparing: Int, val waiting: Int)

internal fun chapterAudioQueueUi(
    entries: List<ChapterAudioQueueEntry>,
    running: ChapterAudioQueueProgress?,
    /**
     * The chapter the one preparation says it is working on. Preferred over the rows' own
     * status, which is a column in the queue's table and so arrives whenever that table is
     * next observed: on the Samsung the sheet listed the preparing chapter under "Up next"
     * because of exactly that lag. The preparation state is instant and in the same view
     * state, so it is the one truth here.
     */
    runningChapterHref: String? = null,
    /** RA-45: the book the running chapter belongs to; another book's row at the same file is not it. */
    runningBookId: String? = null,
    /** D2: whether iOS has stopped the running chapter for now; NONE on Android. */
    pause: PreparationPause = PreparationPause.NONE,
    /** "iPhone"/"iPad" for D2's wording; null keeps Android's. */
    deviceName: String? = null,
    /** Sync only: a chapter fetched from Parrot Cloud is not labelled "from Parrot Cloud". */
    bookStorageEnabled: Boolean = true,
): ChapterAudioQueueUi {
    val isStopped = pause != PreparationPause.NONE && deviceName != null
    val active = entries.firstOrNull { entry ->
        entry.chapterHref == runningChapterHref && sameBook(runningBookId, entry.bookId)
    }
        ?: entries.firstOrNull { entry -> entry.isRunning }
        // iOS put the stopped run back at the head of the queue; an automatic chapter there
        // has not started and keeps "waits for charging".
        ?: entries.firstOrNull { entry -> !entry.isHeld }?.takeIf { entry -> isStopped && !entry.isAutomatic }
    val waiting = entries.filterNot { entry -> entry.jobId == active?.jobId }
    return ChapterAudioQueueUi(
        now = active?.let { entry ->
            val ui = now(entry, running ?: entry.pausedProgress, bookStorageEnabled)
            if (isStopped && pause == PreparationPause.PAUSED) ui.paused(deviceName) else ui
        },
        upNext = waiting.filterNot(ChapterAudioQueueEntry::isAutomatic).map { entry -> row(entry) },
        whileCharging = waiting.filter(ChapterAudioQueueEntry::isAutomatic).map { entry -> row(entry) },
        intro = if (deviceName == null) StringRes.reader_tts_queue_intro else StringRes.reader_tts_queue_intro_ios,
        introArgs = listOfNotNull(deviceName),
    )
}

/** The `ios-prepare-queue-paused` board: "<book> · paused", the plain count and the note. */
private fun ChapterAudioQueueNow.paused(deviceName: String?) = copy(
    isPaused = true,
    sub = bookTitle?.takeIf { title -> title.isNotEmpty() }?.let { StringRes.reader_tts_queue_row_paused },
    note = StringRes.reader_tts_queue_now_progress_plain,
    noteArgs = listOf(done, total),
    pausedNote = StringRes.reader_tts_queue_paused_note_ios,
    pausedNoteArgs = listOfNotNull(deviceName),
)

/**
 * The queue's rows as the sheet needs them. Every row gets its book, whoever asked for it,
 * and a chapter a Worker slice has claimed is running exactly as one asked for by hand is.
 */
internal suspend fun chapterAudioQueueEntries(
    jobs: List<TtsPreparationJob>,
    isDownloadingFromCloud: (TtsPreparationJob) -> Boolean,
    /** Job ids another device is preparing, with its "phone"/"tablet" or null. */
    held: Map<String, String?> = emptyMap(),
    bookTitle: suspend (bookId: String) -> String?,
): List<ChapterAudioQueueEntry> = jobs.map { job ->
    val isHeld = job.jobId in held
    val downloading = isDownloadingFromCloud(job)
    ChapterAudioQueueEntry(
        jobId = job.jobId,
        chapterHref = job.identity.chapterHref,
        chapterTitle = job.chapterTitle,
        bookTitle = bookTitle(job.identity.bookId),
        startSentenceIndex = job.startSentenceIndex,
        // A held job is RUNNING for a moment each slice while cloud first looks; its row stays put.
        isRunning = job.status == TtsPreparationJobStatus.RUNNING && (!isHeld || downloading),
        isAutomatic = job.origin == TtsPreparationJobOrigin.AUTOMATIC,
        isDownloadingFromCloud = downloading,
        bookId = job.identity.bookId,
        isHeld = isHeld,
        heldDeviceKind = held[job.jobId],
    )
}

/**
 * The few seconds between two Worker slices of one charge. [chapterHref] is the chapter
 * that yielded, with where it had got to; null when a chapter has just finished and the
 * next one in line is about to start.
 */
internal data class AutomaticPreparationPause(
    val chapterHref: String?,
    val progress: ChapterAudioQueueProgress?,
)

/**
 * A pause to show after an automatic slice yields or finishes, for at most [holdMs]: the
 * next slice starts within seconds, and without this the sheet and the Settings row would
 * say "0 preparing" in between. Unplugging cancels the slice, which is not a pause and is
 * shown at once. If no slice follows (the storage budget), the pause ends by itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<TtsChapterPreparationState>.automaticPreparationPauses(
    holdMs: Long,
): Flow<AutomaticPreparationPause?> = flow {
    var automatic: TtsChapterPreparationState.Running? = null
    emitAll(
        transformLatest { state ->
            val before = automatic
            automatic = (state as? TtsChapterPreparationState.Running)?.takeIf { running -> running.isAutomatic }
            val pause = when {
                state is TtsChapterPreparationState.Idle && before != null -> AutomaticPreparationPause(
                    before.chapterHref,
                    ChapterAudioQueueProgress(before.done, before.total, before.remainingMs),
                )
                state is TtsChapterPreparationState.Completed && state.isAutomatic ->
                    AutomaticPreparationPause(null, null)
                else -> null
            }
            emit(pause)
            if (pause != null) {
                delay(holdMs)
                emit(null)
            }
        },
    )
}.distinctUntilChanged()

/** Shows the first automatic chapter as being prepared during a [pause]; never ahead of a manual one. */
internal fun List<ChapterAudioQueueEntry>.withAutomaticPause(
    pause: AutomaticPreparationPause?,
): List<ChapterAudioQueueEntry> {
    if (pause == null || any { entry -> !entry.isAutomatic || entry.isRunning }) return this
    val next = firstOrNull()?.takeUnless(ChapterAudioQueueEntry::isHeld) ?: return this
    if (pause.chapterHref != null && pause.chapterHref != next.chapterHref) return this
    return map { entry ->
        if (entry.jobId == next.jobId) entry.copy(isRunning = true, pausedProgress = pause.progress) else entry
    }
}

internal fun chapterAudioQueueSummary(
    entries: List<ChapterAudioQueueEntry>,
    runningChapterHref: String? = null,
): ChapterAudioQueueSummary {
    val active = entries.firstOrNull { entry -> entry.chapterHref == runningChapterHref }
        ?: entries.firstOrNull { entry -> entry.isRunning }
    val preparing = if (active == null) 0 else 1
    return ChapterAudioQueueSummary(preparing, entries.size - preparing)
}

private fun now(
    entry: ChapterAudioQueueEntry,
    running: ChapterAudioQueueProgress?,
    bookStorageEnabled: Boolean,
): ChapterAudioQueueNow {
    val done = running?.done ?: 0
    val total = running?.total ?: 0
    val (note, args) = nowNote(done, total, running?.remainingMs)
    val book = entry.bookTitle?.takeIf { title -> title.isNotEmpty() }
    return ChapterAudioQueueNow(
        jobId = entry.jobId,
        chapterTitle = entry.chapterTitle,
        bookTitle = entry.bookTitle,
        done = done,
        total = total,
        progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
        note = note,
        noteArgs = args,
        isDownloadingFromCloud = entry.isDownloadingFromCloud,
        isAutomatic = entry.isAutomatic,
        sub = when {
            book == null -> null
            entry.isDownloadingFromCloud && bookStorageEnabled -> StringRes.reader_tts_queue_from_cloud
            entry.isAutomatic -> StringRes.reader_tts_queue_now_preparing_while_charging
            else -> StringRes.reader_tts_queue_row_book
        },
        subArgs = listOfNotNull(book),
        stoppedMessage = if (entry.isAutomatic) StringRes.reader_tts_queue_stopped_automatic else null,
    )
}

/** As everywhere else in this feature: before a time is known, the count stands alone. */
private fun nowNote(done: Int, total: Int, remainingMs: Long?): Pair<StringResource, List<Any>> {
    val counts = listOf<Any>(done, total)
    return when (val left = preparedTimeLeftLabel(remainingMs)) {
        null -> StringRes.reader_tts_queue_now_progress_plain to counts
        TimeLeft.UnderMinute -> StringRes.reader_tts_queue_now_progress_short to counts
        is TimeLeft.Minutes -> StringRes.reader_tts_queue_now_progress to counts + left.minutes
        is TimeLeft.Hours ->
            StringRes.reader_tts_queue_now_progress_hours to counts + left.hours + left.minutes
    }
}

/**
 * A waiting chapter's second line names the book when known and the starting audio part
 * when the job begins after the first part. The job carries a zero-based index.
 */
private fun row(entry: ChapterAudioQueueEntry): ChapterAudioQueueRow {
    val book = entry.bookTitle?.takeIf { title -> title.isNotEmpty() }
    if (entry.isHeld) return heldRow(entry, book)
    return ChapterAudioQueueRow(
        jobId = entry.jobId,
        chapterTitle = entry.chapterTitle,
        bookTitle = book,
        sub = when {
            entry.isAutomatic -> book?.let { StringRes.reader_tts_queue_row_waits_for_charging }
            entry.startSentenceIndex > 0 && book != null -> StringRes.reader_tts_queue_row_from_sentence
            entry.startSentenceIndex > 0 -> StringRes.reader_tts_queue_row_from_part
            else -> book?.let { StringRes.reader_tts_queue_row_book }
        },
        subArgs = when {
            !entry.isAutomatic && entry.startSentenceIndex > 0 -> listOfNotNull(book, entry.startSentenceIndex + 1)
            else -> listOfNotNull(book)
        },
        waitsForCharging = entry.isAutomatic,
    )
}

/** "<book> · being prepared on your other phone" (designer item 2); "on another device" when unknown. */
private fun heldRow(entry: ChapterAudioQueueEntry, book: String?): ChapterAudioQueueRow {
    val word = when (entry.heldDeviceKind) {
        "phone" -> StringRes.reader_tts_device_word_phone
        "tablet" -> StringRes.reader_tts_device_word_tablet
        else -> null
    }
    return ChapterAudioQueueRow(
        jobId = entry.jobId,
        chapterTitle = entry.chapterTitle,
        bookTitle = book,
        sub = when {
            book == null -> null
            word != null -> StringRes.reader_tts_queue_row_other_device
            else -> StringRes.reader_tts_queue_row_another_device
        },
        subArgs = when {
            book == null -> emptyList()
            word != null -> listOf(book, word)
            else -> listOf(book)
        },
        held = ChapterAudioQueueHeld(
            a11yStatus = if (word != null) {
                StringRes.reader_tts_queue_a11y_status_other_device
            } else {
                StringRes.reader_tts_queue_a11y_status_another_device
            },
            a11yStatusArgs = listOfNotNull(word),
        ),
    )
}
