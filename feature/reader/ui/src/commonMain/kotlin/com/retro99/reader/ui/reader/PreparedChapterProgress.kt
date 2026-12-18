package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.isFor

/**
 * What the Contents list says about one chapter's audio (design decision 6). Keyed by the
 * comparison form of the href, so two entries that point into the same file share one
 * status — which is the truth, because prepared audio is stored per file.
 */
sealed interface PreparedChapterStatus {

    /** The headphones icon: this chapter plays without pauses. */
    data class Ready(val anotherVoice: Boolean = false) : PreparedChapterStatus

    /** "Audio partly ready · <pct>%" under the title, and no icon (the designer's answer 10). */
    data class PartlyReady(val percent: Int) : PreparedChapterStatus

    /** "Preparing audio · <pct>" under the chapter's title. */
    data class Preparing(val percent: Int) : PreparedChapterStatus

    /**
     * "Queued · next / 2nd / 3rd" under the chapter's title. [position] counts from one,
     * where one is the next chapter to be prepared.
     */
    data class Queued(val position: Int) : PreparedChapterStatus
}

/** A stretch of the chapter progress bar that has audio, as fractions of the whole bar. */
data class PreparedRange(val start: Float, val end: Float)

/**
 * Which stretches of the chapter on screen have audio that will really play: the lighter
 * fill under the read part of the progress bar (design decision 5).
 *
 * It is a list and not one number because of "start from here": the design says "the
 * chapter progress bar's prepared fill starts at the start sentence (left offset), not at
 * 0". A job running forward from the middle is one range that begins where the reader is;
 * once it has wrapped round it is two, the beginning it has filled in and the end it
 * already had. Everything else — a ready chapter, a partial one, a job from the front — is
 * the single range from the left edge that this used to be one number for.
 *
 * A run in progress beats the store, because it is always the further along of the two.
 * A complete chapter of any voice fills the bar because it plays. A partial made with
 * another voice counts for nothing because this reader uses the live voice instead.
 */
internal fun preparedRanges(
    chapterHref: String?,
    audio: TtsPreparedChapterAudio,
    preparation: TtsChapterPreparationState,
    /** RA-45: another book's run at the same chapter file is not this chapter's. */
    bookId: String? = null,
): List<PreparedRange> {
    if (chapterHref == null) return emptyList()
    val running = (preparation as? TtsChapterPreparationState.Running)
        ?.takeIf { state -> state.isFor(bookId, chapterHref) }
    if (running != null) return runningRanges(running)
    return when (audio) {
        is TtsPreparedChapterAudio.Ready -> listOf(PreparedRange(0f, 1f))
        is TtsPreparedChapterAudio.Partial -> fromLeft(audio.done, audio.total)
        TtsPreparedChapterAudio.NotPrepared,
        is TtsPreparedChapterAudio.PartialAnotherVoice,
        -> emptyList()
    }
}

private fun runningRanges(running: TtsChapterPreparationState.Running): List<PreparedRange> {
    val total = running.total
    if (total <= 0) return emptyList()
    val start = running.startSentenceIndex
    if (start <= 0) return fromLeft(running.done, total)
    val end = PreparedRange(fraction(start, total), fraction(running.readyToIndex, total))
    if (!running.isFillingBeginning) return listOf(end)
    // Past the wrap, the forward stretch is finished and whatever is left of the count has
    // gone into the beginning. At the moment of the wrap that is nothing, and a range of no
    // width is not a fill.
    val filled = running.done - (total - start)
    if (filled <= 0) return listOf(end)
    return listOf(PreparedRange(0f, fraction(filled, total)), end)
}

private fun fromLeft(done: Int, total: Int): List<PreparedRange> =
    if (total > 0 && done > 0) listOf(PreparedRange(0f, fraction(done, total))) else emptyList()

/**
 * How much of the chapter is prepared, as one number. Still one number where an amount
 * rather than a place is wanted: the progress bar's accessibility line says "<pct>
 * prepared", which does not care where the audio sits.
 */
internal fun preparedRangeFraction(
    chapterHref: String?,
    audio: TtsPreparedChapterAudio,
    preparation: TtsChapterPreparationState,
    /** RA-45: another book's run at the same chapter file is not this chapter's. */
    bookId: String? = null,
): Float {
    if (chapterHref == null) return 0f
    val running = (preparation as? TtsChapterPreparationState.Running)
        ?.takeIf { state -> state.isFor(bookId, chapterHref) }
    if (running != null) return fraction(running.done, running.total)
    return when (audio) {
        is TtsPreparedChapterAudio.Ready -> 1f
        is TtsPreparedChapterAudio.Partial -> fraction(audio.done, audio.total)
        TtsPreparedChapterAudio.NotPrepared,
        is TtsPreparedChapterAudio.PartialAnotherVoice,
        -> 0f
    }
}

private fun fraction(done: Int, total: Int): Float =
    if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f

/**
 * What each entry of the Contents list says about its audio, keyed by the entry's own href
 * so the list can look itself up directly.
 *
 * Comparison is on [normaliseTocHref], which drops the fragment: that is what makes two
 * entries pointing into one file share a status, and it is the truth rather than a
 * convenience — `chapter-3.xhtml#part-2` has the audio of `chapter-3.xhtml`. A run in
 * progress is the exception (RA-43): its percentage shows under one entry only, the one
 * its start falls in, so two entries never both say "Preparing 13%".
 *
 * A run in progress beats a ready chapter, because it is the newer fact: a chapter being
 * prepared again after a settings change is not ready now. Entries with nothing to say are
 * left out of the map entirely, so the list draws nothing for them.
 */
internal fun contentsChapterStatuses(
    hrefs: List<String>,
    readyHrefs: Set<String>,
    preparation: TtsChapterPreparationState,
    /** Complete chapters whose saved voice differs from the selected voice. */
    anotherVoiceHrefs: Set<String> = emptySet(),
    /** The chapters waiting in the queue, in the order they will be prepared. */
    queuedHrefs: List<String> = emptyList(),
    /** Partly prepared files for the current settings, and how much of each, in percent. */
    partlyReadyPercents: Map<String, Int> = emptyMap(),
    /** RA-45: the book these Contents belong to; another book's run shows nothing here. */
    bookId: String? = null,
    /** Each entry's Contents title, by href, so the run shows under the entry it is named for. */
    titles: Map<String, String> = emptyMap(),
): Map<String, PreparedChapterStatus> {
    val ready = readyHrefs.mapTo(mutableSetOf()) { href -> normaliseTocHref(href) }
    val anotherVoice = anotherVoiceHrefs.mapTo(mutableSetOf()) { href -> normaliseTocHref(href) }
    val partly = partlyReadyPercents.mapKeys { (href, _) -> normaliseTocHref(href) }
    val running = (preparation as? TtsChapterPreparationState.Running)
        ?.takeIf { state -> state.isFor(bookId, state.chapterHref) }
    val runningFile = running?.let { state -> normaliseTocHref(state.chapterHref) }
    val runningPercent = running?.let { state ->
        if (state.total > 0) state.done * 100 / state.total else 0
    }
    // RA-43: one entry shows the run: its own href, else the entry of the file its start falls in.
    val runningHref = running?.let { state ->
        val inFile = hrefs.filter { href -> normaliseTocHref(href) == runningFile }
        val runTitle = state.chapterTitle?.trim()?.takeIf(String::isNotEmpty)
        hrefs.firstOrNull { href -> "#" in state.chapterHref && href == state.chapterHref }
            // RA-44 placed the start among the file's parts once, by text length
            // (preparationChapterTitle), and the run carries that entry's title into its
            // notification and queue card: the same entry shows the percentage here.
            ?: runTitle?.let { title -> inFile.firstOrNull { href -> titles[href]?.trim() == title } }
            ?: run {
                // shortcut: a run named by no entry (a range label) is placed by sentence count;
                // no Contents entry names it, so no other line can disagree.
                val share = if (state.total > 0) state.startSentenceIndex.toDouble() / state.total else 0.0
                inFile.getOrNull((share * inFile.size).toInt().coerceIn(0, (inFile.size - 1).coerceAtLeast(0)))
            }
    }
    // Keyed by file, so two contents entries into one XHTML share one place in the queue,
    // which is the truth: the queue holds one job per file.
    val queued = queuedHrefs
        .map { href -> normaliseTocHref(href) }
        .filterNot { file -> file == runningFile }
        .distinct()
        .withIndex()
        .associate { (index, file) -> file to index + 1 }
    return hrefs.mapNotNull { href ->
        val file = normaliseTocHref(href)
        when {
            href == runningHref && runningPercent != null ->
                href to PreparedChapterStatus.Preparing(runningPercent)
            // The run's other entries are being prepared too; no second percentage, and not ready.
            file == runningFile -> null
            // Waiting its turn is newer than anything on disk: a chapter queued again after
            // a settings change is not ready now.
            queued.containsKey(file) -> href to PreparedChapterStatus.Queued(queued.getValue(file))
            file in ready -> href to PreparedChapterStatus.Ready(file in anotherVoice)
            file in partly -> href to PreparedChapterStatus.PartlyReady(partly.getValue(file))
            else -> null
        }
    }.toMap()
}

/**
 * The legend explains the headphones icon, so it appears only where there is an icon to
 * explain. A chapter merely being prepared has none yet.
 */
internal fun contentsShowsAudioLegend(statuses: Map<String, PreparedChapterStatus>): Boolean =
    statuses.values.any { status -> status is PreparedChapterStatus.Ready }
