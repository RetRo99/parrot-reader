package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel

/** Restoring a locator (including accepting a conflict) isn't a new reading checkpoint. */
internal class RestoredPositionSaveGuard(private val ownDeviceId: () -> String? = { null }) {
    private var restored: PositionUiModel? = null
    private var written: PositionUiModel? = null

    /** A place went to the save coordinator (a page turn, a close). */
    fun wrote(position: PositionUiModel) {
        written = position
    }

    private var readAloudSeen = false
    private var reported: PositionUiModel? = null
    private var reportedUnplaced = false
    private var followPending = false
    private var reportedChapter: String? = null
    private var reportedNearStart = false

    // Places read aloud already reported or the guard already followed to, newest last. The follow rule never adopts one of them again:
    // a reload that lands on an earlier place is no page turn read aloud caused (round 8, item 3). A real move back onto one is saved
    // by the next report, which names the page then shown, one sentence later.
    private val earlier = ArrayDeque<PositionUiModel>()

    /** This reader wrote a place since it opened (a page report or the close): a routine sync of it may still be waiting. */
    val hasWritten: Boolean get() = written != null

    /**
     * Read aloud reported a sentence or an audio time since the last restore, while the reader was at [at] (null: no place was
     * known yet, so the next one is read aloud's). Only that place counts as read aloud's: a later reset to a chapter start, or
     * a reload, that read aloud did not report is not (round 6, item 2).
     */
    fun readAloudReported(at: PositionUiModel? = null, chapterHref: String? = null, nearChapterStart: Boolean = false) {
        readAloudSeen = true
        remember(restored) // shouldSave forgets it at the first save, and a reload can still land on it
        remember(reported)
        reported = at
        reportedUnplaced = at == null
        followPending = true
        reportedChapter = chapterHref?.substringBefore('#')
        reportedNearStart = nearChapterStart
    }

    private fun remember(place: PositionUiModel?) {
        if (place == null || earlier.any { it.samePlaceAs(place) }) return
        earlier.addLast(place)
        if (earlier.size > EARLIER_PLACES) earlier.removeFirst()
    }

    private fun isEarlier(place: PositionUiModel) = earlier.any { it.samePlaceAs(place) }

    /**
     * A hidden reader (Home's Listen) saves a place (page report or close) only when it is the place read aloud reported since the
     * restore and it differs from the last one written, or from the stored one when none was written. So a move back
     * (previous sentence or chapter) read aloud reported is saved, the first place of a never-opened book is saved, and a reset to
     * a chapter start or a reload that read aloud did not report, or the same place again, is not.
     */
    fun movedOnSinceLastWrite(position: PositionUiModel): Boolean {
        if (!readAloudSeen) return false
        if (reportedUnplaced) {
            reported = position
            reportedUnplaced = false
        }
        // The real order (round 7): read aloud reports the sentence first, while the reader still shows the old page, and the page turn
        // it causes is reported after. So the first new place after a report is read aloud's own, unless it is only a reset to the
        // start of the chapter read aloud was reading deeper in (a reload), which it never reported.
        val last = reported
        if (followPending && last != null && !last.samePlaceAs(position) && !isEarlier(position) &&
            (reportedNearStart || !position.resetsToChapterStart(last)) && position.isOnReportedChapter(last)
        ) {
            remember(last)
            reported = position
            followPending = false
        }
        if (reported?.samePlaceAs(position) != true) return false
        val before = written ?: restored ?: return true
        return !before.samePlaceAs(position)
    }

    /**
     * The chapter the report names, or the one next to the place reported: at a hand-over the report can still name the chapter that
     * ended while the voice already reads the first sentence of the next (or the last of the one before), and its page turn goes there.
     */
    private fun PositionUiModel.isOnReportedChapter(last: PositionUiModel): Boolean {
        if (reportedChapter == null || href.substringBefore('#') == reportedChapter) return true
        val here = chapterIndex ?: return false
        val there = last.chapterIndex ?: return false
        return kotlin.math.abs(here - there) == 1
    }

    private fun PositionUiModel.resetsToChapterStart(from: PositionUiModel) =
        href == from.href && (progression ?: 0.0) <= 0.0 && (from.progression ?: 0.0) > 0.0

    private fun PositionUiModel.samePlaceAs(other: PositionUiModel) =
        href == other.href && progression == other.progression &&
            totalProgression == other.totalProgression && cssSelector == other.cssSelector

    fun restored(position: PositionUiModel?) {
        restored = position
        readAloudSeen = false
        reported = null
        reportedUnplaced = false
        followPending = false
        reportedChapter = null
        reportedNearStart = false
        earlier.clear()
    }

    // The element a page starts with follows the layout, which settles after the open: this device's own place named by
    // another element at the same progression is the same page, not reading. A place another device wrote keeps its element.
    private fun PositionUiModel.isOwnPlace() = sourceDeviceId != null && sourceDeviceId == ownDeviceId()

    fun shouldSave(position: PositionUiModel, audioTimestampMs: Long?): Boolean {
        val initial = restored ?: return true
        val sameText = initial.href == position.href &&
            initial.progression == position.progression &&
            initial.totalProgression == position.totalProgression &&
            (initial.cssSelector == position.cssSelector || (initial.progression != null && initial.isOwnPlace()))
        // Null means this surface isn't observing narration (e.g. opening the ebook of a
        // read-aloud copy). It must not erase an existing audio checkpoint on restoration.
        val sameAudio = audioTimestampMs == null ||
            (initial.audioTimestampMs ?: 0L) == audioTimestampMs
        if (sameText && sameAudio) return false
        restored = null
        return true
    }
}

/**
 * Whether read aloud's sentence [sentenceIndex] (from 0) of [sentenceCount] sentences is among the first of its chapter, so a place at the
 * chapter's start can be the page it reads on and not only a reload's reset (round 8, item 4).
 */
internal fun isNearChapterStart(sentenceIndex: Int, sentenceCount: Int): Boolean =
    sentenceIndex < maxOf(1, (sentenceCount + 19) / 20) // the first twentieth, rounded up, and at least the first sentence

private const val EARLIER_PLACES = 16
