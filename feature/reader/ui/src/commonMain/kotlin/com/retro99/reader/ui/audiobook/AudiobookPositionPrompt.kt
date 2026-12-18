package com.retro99.reader.ui.audiobook

import com.retro99.reader.domain.audio.audiobookResumeTarget
import com.retro99.base.result.CompletableResult
import com.retro99.books.ui.components.ConflictSide
import com.retro99.reader.domain.model.ConflictDecision
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.usecase.arrivalConflict
import com.retro99.reader.ui.model.PositionConflictUiModel
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.model.afterFailedChoice
import com.retro99.reader.ui.model.toUiData
import com.retro99.reader.ui.playback.auto.movedSince
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class AudiobookPromptState(
    val conflict: PositionConflictUiModel? = null,
    val settleBar: PositionSettleUi? = null,
    val isResolving: Boolean = false,
    val resolvingSide: ConflictSide? = null,
    val error: Boolean = false,
    val remoteName: String = "",
    val thisDeviceName: String = "",
)

/**
 * What the Android audiobook player asks and shows about a position from somewhere else
 * (docs/position-ask-backward-spec.md, "Where and when the person sees it"): the dialog on Ask, the
 * quiet bars on keep-this and move-to-other, and the bar for a position that arrives while playing.
 * It never moves the player: [open] and [choose] return where to go.
 */
internal class AudiobookPositionPrompt(
    private val resolveLocal: suspend (ReadingProgressResult.Conflict) -> CompletableResult,
    private val resolveRemote: suspend (ReadingProgressResult.Conflict) -> CompletableResult,
    private val withCurrentGeneration: suspend (ReadingProgressResult.Conflict) -> ReadingProgressResult.Conflict?,
    remoteName: String,
    thisDeviceName: String,
    /** The open decision is made: until then the player sits at the start of the book, not at the saved place. */
    private val isDecided: () -> Boolean = { true },
    private val latestArrival: suspend () -> PositionDomainModel? = { null },
    private val currentPlace: () -> PositionDomainModel? = { null },
) {
    private val _state = MutableStateFlow(AudiobookPromptState(remoteName = remoteName, thisDeviceName = thisDeviceName))
    val state: StateFlow<AudiobookPromptState> = _state

    private var restored: PositionDomainModel? = null
    private var lastSaved: PositionDomainModel? = null
    private var lastPropagated: PositionDomainModel? = null

    /** How the dialog and bars name the other copy and this device (known a moment after the screen opens). */
    fun names(remoteName: String, thisDeviceName: String) =
        _state.update { it.copy(remoteName = remoteName, thisDeviceName = thisDeviceName) }

    /** Shows what the open decision calls for and returns the place to start from. */
    fun open(result: ReadingProgressResult?): PositionDomainModel? {
        val target = when (result) {
            null -> return null
            is ReadingProgressResult.Resolved -> result.position
            is ReadingProgressResult.Conflict -> when (result.decision) {
                ConflictDecision.Silence -> result.localPosition
                ConflictDecision.Ask -> {
                    _state.update { it.copy(conflict = result.toUiData().conflict) }
                    result.localPosition
                }
                is ConflictDecision.KeepThis -> {
                    _state.update { it.copy(settleBar = bar(result, movedToOther = false)) }
                    result.localPosition
                }
                is ConflictDecision.MoveToOther -> {
                    _state.update { it.copy(settleBar = bar(result, movedToOther = true)) }
                    result.remotePosition
                }
            }
        }
        restored(target)
        return target
    }

    /** A position reached this device while the player is open: the bar, never a move or a question. */
    fun arrived(current: PositionDomainModel?, arrived: PositionDomainModel) {
        val state = _state.value
        if (state.conflict != null || state.isResolving) return
        val here = current ?: return
        val candidates = arrivalConflict(here, arrived) ?: return
        _state.update { it.copy(settleBar = bar(candidates, movedToOther = false, whileOpen = true)) }
    }

    /** The person's answer, from the dialog or a bar. Returns the place to go to, or null when writing failed. */
    suspend fun choose(useLocal: Boolean, shown: PositionSettleUi? = null): PositionDomainModel? {
        val before = _state.value
        if (before.isResolving) return null
        val settle = shown != null
        var candidates = if (shown == null) before.conflict?.candidates
            else shown.takeIf { before.conflict == null && it == before.settleBar }?.candidates
        candidates ?: return null
        _state.update {
            it.copy(
                isResolving = true, error = false,
                resolvingSide = if (useLocal) ConflictSide.Local else ConflictSide.Remote,
            )
        }
        // The quiet bar leaves saving enabled, including after applying its first choice.
        if (settle) {
            candidates = withCurrentGeneration(candidates) ?: candidates
        }
        val result = if (useLocal) resolveLocal(candidates) else resolveRemote(candidates)
        if (result.isErr) {
            val latest = if (settle) latestArrival() else null
            val refreshed = shown?.afterFailedChoice(currentPlace(), latest)
            _state.update { it.copy(isResolving = false, resolvingSide = null, error = !settle, settleBar = refreshed) }
            return null
        }
        val selected = if (useLocal) candidates.localPosition else candidates.remotePosition
        restored(selected)
        _state.update {
            it.copy(
                conflict = null, isResolving = false, resolvingSide = null, error = false,
                // The bar answers once and mirrors itself, so the answer can be undone once.
                settleBar = if (settle) it.settleBar?.copy(movedToOther = !useLocal) else it.settleBar,
            )
        }
        return selected
    }

    fun dismissBar(shown: PositionSettleUi? = null) = _state.update {
        if (it.isResolving || shown != null && shown != it.settleBar) it else it.copy(settleBar = null)
    }

    /** This place was restored or chosen, not played: it must not be saved as new listening. */
    fun restored(position: PositionDomainModel?) {
        restored = position
        lastSaved = position
        lastPropagated = position
    }

    /**
     * Pause and close move the linked copies to the saved place, once per place, even when a routine save stored it a moment
     * earlier. Ask after [shouldSave].
     */
    fun shouldPropagate(position: PositionDomainModel): Boolean {
        if (!isDecided() || _state.value.conflict != null) return false
        if (position.movedSince(lastSaved) || !position.movedSince(lastPropagated)) return false
        lastPropagated = position
        return true
    }

    /**
     * Nothing is saved before the open decision, nor while the dialog is up, nor the place the player was only put at, nor a place
     * that has not moved since the last save. A true answer counts as that save: ask once per save.
     */
    fun shouldSave(position: PositionDomainModel): Boolean {
        if (!isDecided() || _state.value.conflict != null) return false
        val place = restored
        if (place != null) {
            if (place.chapterIndex == position.chapterIndex && place.audioTimestampMs == position.audioTimestampMs) return false
            restored = null
        }
        if (!position.movedSince(lastSaved)) return false
        lastSaved = position
        return true
    }

    private fun bar(candidates: ReadingProgressResult.Conflict, movedToOther: Boolean, whileOpen: Boolean = false) =
        PositionSettleUi(candidates, _state.value.remoteName, _state.value.thisDeviceName, movedToOther, whileOpen)
}

/** The place this device holds, to show at once while the open decision still waits for its sync (QA-BUG-0377). */
internal fun ReadingProgressResult?.localPlace(): PositionDomainModel? = when (this) {
    null -> null
    is ReadingProgressResult.Resolved -> position
    is ReadingProgressResult.Conflict -> localPosition
}

/**
 * The file and offset the screen shows before the player exists: the decided place, or the start
 * of the book when the decision leaves none (a finished book, nothing saved). The decision always
 * replaces the early place, so a wrong one never stays on screen (QA-BUG-0377).
 */
internal fun placeToShow(position: PositionDomainModel?, trackDurationsMs: List<Long>?, trackCount: Int): Pair<Int, Long> =
    position?.let { audiobookResumeTarget(it, trackDurationsMs, trackCount) } ?: (0 to 0L)

/**
 * Where Play starts once the open decision is known: what it chose, or, when it could not be made
 * (the second read of the saved place failed), the early place already on screen instead of Track 1 (QA-BUG-0417).
 */
internal fun resumeAfterOpenRead(readFailed: Boolean, decided: PositionDomainModel?, early: PositionDomainModel?): PositionDomainModel? =
    if (readFailed) early else decided
