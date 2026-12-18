package com.retro99.reader.domain.model

import com.retro99.database.api.books.PositionRule
import com.retro99.database.api.books.ReadingPlace
import com.retro99.database.api.books.positionRule
import com.retro99.sync.domain.ObservedTime

/**
 * Why a same-copy position difference is settled the way it is: the dialog is only for
 * genuinely ambiguous candidates; obvious answers settle themselves with, at most, a
 * quiet bar in the reader (§1 of the position-prompt spec).
 */
sealed interface ConflictDecision {

    /** The same place: keep this device's position, say nothing. */
    data object Silence : ConflictDecision

    /**
     * This device is newer and further. The reader keeps its position and shows the
     * settle bar offering the other side once ("Kept your place · 86% / Use 78%").
     */
    data class KeepThis(
        /** The other position, applied when the person taps the bar's action. */
        val otherPosition: PositionDomainModel,
    ) : ConflictDecision

    /**
     * The other position is newer and further. The reader moves to it and shows the
     * settle bar offering the way back once ("Moved to 86% / Go back to 78%").
     */
    data class MoveToOther(
        /** The losing position, restored when the person taps the bar's action. */
        val losingPosition: PositionDomainModel,
    ) : ConflictDecision

    /** Mixed (one newer, the other further), a missing timestamp, or a missing percent. */
    data object Ask : ConflictDecision

    /** True when the difference needs the interactive dialog; false settles itself. */
    val isInteractive: Boolean
        get() = this is Ask
}

/**
 * The spec's rule (docs/position-ask-backward-spec.md), shared with the sync engine:
 * - the same place (5 Readium blocks, 1 minute, or 1%) → [ConflictDecision.Silence]
 * - other newer and further → [ConflictDecision.MoveToOther]
 * - this device newer and further → [ConflictDecision.KeepThis]
 * - anything else, including a missing reading time → [ConflictDecision.Ask]
 */
fun conflictDecision(
    localPosition: PositionDomainModel,
    remotePosition: PositionDomainModel,
): ConflictDecision {
    val (localTime, remoteTime) = ObservedTime.readingTimes(
        localPosition.observedAt, localPosition.timestamp, remotePosition.observedAt, remotePosition.timestamp,
    )
    return when (positionRule(localPosition.readingPlace(), localTime, remotePosition.readingPlace(), remoteTime)) {
        PositionRule.SamePlace -> ConflictDecision.Silence
        PositionRule.KeepThis -> ConflictDecision.KeepThis(remotePosition)
        PositionRule.MoveToOther -> ConflictDecision.MoveToOther(localPosition)
        PositionRule.Ask -> ConflictDecision.Ask
    }
}

private fun PositionDomainModel.readingPlace() =
    ReadingPlace(locatorHref, position, totalProgression, bookTimeMs, audioTimestampMs, chapterIndex)
