package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.ui.reader.NarrationFilePlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** Why a headless (Android Auto, background) session saves its position. */
enum class HeadlessSaveReason(val propagatesToLinkedCopies: Boolean) {
    Periodic(propagatesToLinkedCopies = false),
    ChapterEnd(propagatesToLinkedCopies = false),

    /** Pausing ends a listening stretch. */
    Pause(propagatesToLinkedCopies = true),

    /** The session's final position. */
    Close(propagatesToLinkedCopies = true),
}

/**
 * Saves a headless session's position and, when listening stops (pause or close), moves the
 * other linked copies there too, as the in-app players do. [propagate] is
 * `PropagateToLinkedCopiesUseCase`, which respects the "Update linked copies" setting.
 * Saves nothing when the place has not moved since the last save, and moves the linked copies only to a place
 * they were not moved to yet. Never throws, except for cancellation.
 *
 * @param save returns whether the position was saved; a failed save doesn't propagate.
 */
class HeadlessPositionSaver(
    private val save: suspend (PositionDomainModel) -> Boolean,
    private val propagate: suspend (PositionDomainModel) -> Unit,
    private val observedAt: () -> String = { Clock.System.now().toString() },
    private val onError: (Exception, String) -> Unit,
    private val rememberNarrationFile: (String) -> Unit = {},
) {
    private val saveLock = Mutex()
    private var lastSaved: PositionDomainModel? = null
    private var lastSavedAudioFile: String? = null
    private var lastPropagated: PositionDomainModel? = null

    suspend fun save(position: PositionDomainModel, reason: HeadlessSaveReason, audioFile: String? = null) {
        saveLock.withLock { saveLocked(position, reason, audioFile) }
    }

    private suspend fun saveLocked(position: PositionDomainModel, reason: HeadlessSaveReason, audioFile: String?) {
        if (position.movedSince(lastSaved) || audioFile != null && audioFile != lastSavedAudioFile) {
            val chapterHref = position.locatorHref
            val audioMs = position.audioTimestampMs
            val stamped = if (audioFile != null && chapterHref != null && audioMs != null) {
                position.copy(observedAt = position.observedAt ?: observedAt())
            } else position
            val saved = try {
                save(stamped)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e, "HeadlessSession: Failed to save position")
                false
            }
            if (!saved) return
            lastSaved = stamped
            lastSavedAudioFile = audioFile
            if (audioFile != null && chapterHref != null && audioMs != null) {
                try {
                    rememberNarrationFile(NarrationFilePlace.encode(chapterHref, audioMs, audioFile, stamped.observedAt))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e, "HeadlessSession: Failed to save narration file")
                }
            }
        }
        // A pause just after a periodic save has nothing new to save, but the linked copies still lag behind.
        if (!reason.propagatesToLinkedCopies || !position.movedSince(lastPropagated)) return
        try {
            propagate(position.copy(observedAt = observedAt()))
            lastPropagated = position
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e, "HeadlessSession: Failed to update linked copies")
        }
    }
}
