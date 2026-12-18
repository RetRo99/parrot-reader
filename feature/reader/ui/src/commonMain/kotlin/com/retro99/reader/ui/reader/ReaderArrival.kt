package com.retro99.reader.ui.reader

import com.retro99.reader.domain.model.ConflictDecision
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.conflictDecision
import com.retro99.server.api.KOSYNC_SOURCE_DEVICE_PREFIX
import com.retro99.reader.domain.usecase.arrivalConflict
import com.retro99.reader.ui.model.PositionSettleUi

/**
 * What an open reader shows when another position reaches this device
 * (docs/position-ask-backward-spec.md, "A book already open").
 */
internal fun readerArrivalBar(
    state: ReaderViewState,
    current: PositionDomainModel?,
    arrived: PositionDomainModel,
): PositionSettleUi? {
    // Never interrupts: a waiting prompt, or a choice being written, already holds both positions.
    if (state.blocksPositionSave || state.isResolvingConflict) return null
    val position = current ?: return null
    val candidates = arrivalConflict(position, arrived) ?: return null
    return PositionSettleUi(
        candidates = candidates,
        remoteName = state.conflictServerName,
        thisDeviceName = state.thisDeviceName,
        movedToOther = false,
        whileOpen = true,
    )
}

/** Only a prompt that waits for an answer stops the reader saving; the quiet bar does not. */
internal val ReaderViewState.blocksPositionSave: Boolean get() = positionConflict != null || linkedResumeOffer != null

/** An answer later than this after the open asks instead of moving: the person has long been reading. */
internal const val LATE_ARRIVAL_WINDOW_MILLIS = 10_000L

/** A book open longer than this asks instead of moving, whenever the answer came. */
internal const val OPEN_TOO_LONG_MILLIS = 20_000L

/** What has happened in the open reader since it opened, for deciding whether a late place may move it. */
internal data class OpenActivity(
    /** The locator left the place the book opened at. */
    val pageTurned: Boolean = false,
    /** Any panel, sheet, search, selection or listening was used, even if it is closed again. */
    val panelUsed: Boolean = false,
    /** Time from asking KOReader at the open to the answer. */
    val sinceRequestMillis: Long = 0,
    /** Time the book has been open. */
    val openForMillis: Long = 0,
) {
    val touched: Boolean get() = pageTurned || panelUsed
}

/** True when the person has something in use that a place moving under it would break: a panel, search, selection, a highlight sheet. */
internal fun ReaderViewState.isInUse(): Boolean =
    isSettingsVisible || isContentsVisible || isVoiceSettingsVisible || isChapterAudioQueueVisible || isListenSheetVisible ||
        isBookSearchVisible || isFindBarVisible || bookSearchQuery.isNotBlank() || isListening ||
        saved.selection != null || saved.detailId != null || saved.noteEditorId != null || saved.selectionNoteDraft != null || saved.definition != null ||
        saved.dictionaryEntry != null || saved.lookUp != null || saved.isExportVisible

/**
 * A place from KOReader sync that arrives after the open's wait for it (a slow server) moves the open reader only when the
 * person has not touched it at all since it opened (no page turn, no panel, no search, no selection), the answer came within
 * [LATE_ARRIVAL_WINDOW_MILLIS], the book has been open no longer than [OPEN_TOO_LONG_MILLIS], and the place is newer and
 * further on: the same answer the open would have given had the server been quick. In every other case [readerArrivalBar]
 * offers it as for any arrival. Places from other destinations keep that rule and never move the screen.
 */
internal fun readerArrivalMovesOpenReader(
    state: ReaderViewState,
    /** The place the book opened at, with the time it was read: not the screen's place, which is dated now. */
    opened: PositionDomainModel?,
    arrived: PositionDomainModel,
    activity: OpenActivity,
): Boolean {
    if (activity.touched || state.isInUse()) return false
    if (activity.sinceRequestMillis > LATE_ARRIVAL_WINDOW_MILLIS || activity.openForMillis > OPEN_TOO_LONG_MILLIS) return false
    if (state.blocksPositionSave || state.isResolvingConflict) return false
    if (arrived.sourceDeviceId?.startsWith(KOSYNC_SOURCE_DEVICE_PREFIX) != true) return false
    val position = opened ?: return false
    return conflictDecision(position, arrived) is ConflictDecision.MoveToOther
}

/** The "Moved to X / Go back" bar for a late move: the way back to the place the person had is never lost. */
internal fun lateMoveBar(state: ReaderViewState, current: PositionDomainModel, arrived: PositionDomainModel) = PositionSettleUi(
    candidates = ReadingProgressResult.Conflict(current, arrived, ConflictDecision.MoveToOther(current)),
    remoteName = state.conflictServerName,
    thisDeviceName = state.thisDeviceName,
    movedToOther = true,
    whileOpen = true,
)

/**
 * True when the locator now differs from the one the book opened at. A locator with no progression cannot be shown to be the
 * same place, so it counts as a move (the late place then asks instead of moving).
 */
internal fun openPlaceMoved(opened: Pair<String?, Double?>, href: String?, progression: Double?): Boolean {
    if (opened.first != href) return true
    val before = opened.second ?: return true
    progression ?: return true
    return kotlin.math.abs(before - progression) >= OPEN_PLACE_TOLERANCE
}

private const val OPEN_PLACE_TOLERANCE = 0.0001

/** The place the open put on the screen, as the domain model the rule compares: the stored reading with its own time. */
internal fun ReadingProgressResult.placeOnOpen(): PositionDomainModel? = when (this) {
    is ReadingProgressResult.Resolved -> position
    is ReadingProgressResult.Conflict -> if (decision is ConflictDecision.MoveToOther) remotePosition else localPosition
}
