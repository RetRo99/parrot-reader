package com.retro99.reader.ui.reader

import com.retro99.books.domain.BookLength
import com.retro99.reader.ui.model.PositionUiModel

/** What moved the reader (R3): each leaves a return point, except [SEARCH_STEP]. */
enum class JumpKind(val leavesPoint: Boolean = true) {
    CONTENTS, MARK, SEARCH, SEARCH_STEP(leavesPoint = false), LINK, SCRUB,
    /** A comic page picked on the page strip. */ PAGE,
    /** A place chosen from the position-conflict prompt, the Positions panel or the resume offer. */ POSITION,
}

/** A place the reader can go back (or forward) to, and the kind of jump that left it. */
data class ReturnPoint(val place: PositionUiModel, val kind: JumpKind)

data class ReturnStep(val to: ReturnPoint, val history: ReturnHistory)

internal const val RETURN_HISTORY_CAP = 10

/** The short back and forward history behind the return dot. Per session, never saved. */
data class ReturnHistory(
    val back: List<ReturnPoint> = emptyList(),
    val forward: List<ReturnPoint> = emptyList(),
) {
    val backTarget: ReturnPoint? get() = back.lastOrNull()
    val forwardTarget: ReturnPoint? get() = forward.lastOrNull()

    /** The reader leaves [from] by a [kind] jump: it becomes the back target, and forward is dropped. */
    fun jumped(from: PositionUiModel?, kind: JumpKind): ReturnHistory {
        if (!kind.leavesPoint || from == null) return this
        val top = backTarget
        // Chosen positions and confirmed search landings can be distinct within one pagination bucket.
        val precise = kind == JumpKind.POSITION || kind == JumpKind.SEARCH ||
            top?.kind == JumpKind.POSITION || top?.kind == JumpKind.SEARCH
        val sameTop = top != null && if (precise) {
            top.place.sameReturnLocation(from)
        } else !pageChanged(top.place, null, from, null)
        val kept = if (sameTop) back else back.pushed(ReturnPoint(from, kind))
        return ReturnHistory(kept, emptyList())
    }

    /** One step back: the target, and the history with [here] ready as the way forward. Null when there is nowhere to go. */
    fun goBack(here: PositionUiModel?): ReturnStep? {
        val to = backTarget ?: return null
        return ReturnStep(to, ReturnHistory(back.dropLast(1), if (here == null) forward else forward.pushed(ReturnPoint(here, to.kind))))
    }

    /** One step forward, undoing a back; [here] goes back on the back list. */
    fun goForward(here: PositionUiModel?): ReturnStep? {
        val to = forwardTarget ?: return null
        return ReturnStep(to, ReturnHistory(if (here == null) back else back.pushed(ReturnPoint(here, to.kind)), forward.dropLast(1)))
    }

    /**
     * The reader went back to [origin] by a way other than Back (the "Back to where I was" pill): the points from there on are
     * used up, and [here] is the way forward. A history that does not hold [origin] stays as it is.
     */
    fun returnedTo(origin: PositionUiModel, here: PositionUiModel?): ReturnHistory {
        val at = back.indexOfLast { it.place.sameReturnLocation(origin) }
        if (at < 0) return this
        val left = back[at]
        return ReturnHistory(back.take(at), if (here == null) forward else forward.pushed(ReturnPoint(here, left.kind)))
    }

    private fun List<ReturnPoint>.pushed(point: ReturnPoint): List<ReturnPoint> = (this + point).takeLast(RETURN_HISTORY_CAP)
}

internal fun PositionUiModel.sameReturnLocation(other: PositionUiModel): Boolean =
    href == other.href &&
        (position == null || other.position == null || position == other.position) &&
        (progression == null || other.progression == null || progression == other.progression) &&
        (totalProgression == null || other.totalProgression == null || totalProgression == other.totalProgression) &&
        (cssSelector == null || other.cssSelector == null || cssSelector == other.cssSelector) &&
        (textAnchor == null || other.textAnchor == null || textAnchor == other.textAnchor)

/** How a return point is named: its page, else its place in the book, else nothing to say. */
internal sealed interface ReturnWhere {
    data class Page(val number: Int) : ReturnWhere
    data class Percent(val percent: Int) : ReturnWhere
    data object Unknown : ReturnWhere
}

internal fun returnWhere(place: PositionUiModel, length: BookLength? = null): ReturnWhere = when {
    place.position != null -> ReturnWhere.Page(place.position!!)
    place.totalProgression != null -> ReturnWhere.Percent(bookPercent(place.totalProgression, length))
    else -> ReturnWhere.Unknown
}

/**
 * The one path every jump takes: the read-aloud hook ([onDeliberateJump], QA-BUG-0724: the start moves to where the
 * jump lands) and the history.
 */
internal class ReturnTracker(private val onDeliberateJump: () -> Unit) {
    var history: ReturnHistory = ReturnHistory()
        private set

    fun jumped(from: PositionUiModel?, kind: JumpKind) {
        onDeliberateJump()
        history = history.jumped(from, kind)
    }

    /** One step back (a deliberate jump to the returned place); null, and no jump, when there is no way back. */
    fun back(here: PositionUiModel?): ReturnPoint? = history.goBack(here)?.let { step ->
        onDeliberateJump()
        history = step.history
        step.to
    }

    fun forward(here: PositionUiModel?): ReturnPoint? = history.goForward(here)?.let { step ->
        onDeliberateJump()
        history = step.history
        step.to
    }

    /** The pill went back to [origin] without Back: see [ReturnHistory.returnedTo]. History only, no jump (the caller's navigation reports it). */
    fun returnedTo(origin: PositionUiModel, here: PositionUiModel?): ReturnHistory {
        history = history.returnedTo(origin, here)
        return history
    }

    fun clear() {
        history = ReturnHistory()
    }
}

/** Where on the chapter shown ([hereHref]) the scrubber draws the return dot: the back target's place when it is in this chapter. */
internal fun returnDotAt(history: ReturnHistory, hereHref: String?): Float? {
    val place = history.backTarget?.place ?: return null
    if (hereHref == null || place.href.substringBefore('#') != hereHref.substringBefore('#')) return null
    return place.progression?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)?.toFloat()
}

/** TalkBack steps the scrubber one notch at a time and each step finishes; steps this close together are one scrub, one return point. */
internal const val SCRUB_RUN_GAP_MS = 1_500L

internal fun scrubContinuesRun(lastScrubAtMs: Long, nowMs: Long): Boolean =
    lastScrubAtMs != Long.MIN_VALUE && nowMs - lastScrubAtMs in 0..SCRUB_RUN_GAP_MS
