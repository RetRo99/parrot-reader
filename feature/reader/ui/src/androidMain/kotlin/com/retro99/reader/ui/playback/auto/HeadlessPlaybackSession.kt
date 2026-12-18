package com.retro99.reader.ui.playback.auto

import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.nowMillis
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.usecase.PropagateToLinkedCopiesUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.reader.ui.media.HeadlessMediaOverlayPlayer
import com.retro99.reader.ui.media.smil.SmilLoadingManager
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.sync.domain.RoutineSyncScheduler
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.readium.r2.shared.util.Url
import kotlin.time.Clock

private const val TAG = "čič123"

/**
 * Manages a headless playback session for a single book.
 *
 * This class handles:
 * - Starting/stopping playback
 * - Chapter navigation
 * - Periodic position saving
 * - Resource cleanup
 *
 * Created by [HeadlessSessionFactory], not registered in Koin.
 */
class HeadlessPlaybackSession(
    val serverId: String,
    val bookUuid: String,
    val bookTitle: String,
    val coverUrl: String?,
    private val publication: EpubPublication,
    private val player: HeadlessMediaOverlayPlayer,
    private val smilLoadingManager: SmilLoadingManager,
    private val saveProgressUseCase: SaveReadingProgressUseCase,
    private val propagateToLinkedCopiesUseCase: PropagateToLinkedCopiesUseCase,
    private val syncNowUseCase: SyncNowUseCase,
    private val analytics: Analytics,
    private val exoPlayer: ExoPlayer,
    private val initialChapterHref: String?,
    private val initialPositionMs: Long?,
    /** The saved position's text progression and the audio file it was saved in: they name the file of a multi-file chapter (QA-BUG-0257). */
    private val initialProgression: Double? = null,
    private val initialAudioFile: String? = null,
    rememberNarrationFile: (String) -> Unit = {},
    savePlace: Boolean = true,
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val routineSyncScheduler = RoutineSyncScheduler(
        scope = scope,
        nowMillis = ::nowMillis,
        requestSync = { routineSchedule ->
            syncNowUseCase(
                SyncRequest(
                    reason = SyncTriggerReason.ROUTINE_PROGRESS,
                    scope = SyncScope.Books(setOf(bookUuid)),
                    urgency = SyncUrgency.ROUTINE,
                    routineSchedule = routineSchedule,
                ),
            )
        },
    )
    private val positionSaver = if (!savePlace) null else HeadlessPositionSaver(
        save = { position ->
            val result = saveProgressUseCase(position)
                .onSuccess { routineSyncScheduler.markDirty() }
            Log.d(TAG, "HeadlessSession: Saved position at ${position.audioTimestampMs} ms")
            result.isOk
        },
        rememberNarrationFile = rememberNarrationFile,
        // Listening in the car moves the other linked copies too, as the in-app players do.
        propagate = { position ->
            propagateToLinkedCopiesUseCase(
                serverId = position.serverId,
                bookUuid = position.bookUuid,
                position = position,
            )
        },
        onError = { exception, _ -> analytics.logException(exception, DiagnosticContext(screen = "reader", operation = "headless_playback", outcome = "failed")) },
    )
    private var positionSaveJob: Job? = null
    private val finalSave = CompletableDeferred<Unit>()
    private var closing = false
    private var currentChapterHref: String? = initialChapterHref

    // Position save interval in milliseconds
    private val positionSaveIntervalMs = 30_000L

    init {
        player.onPaused = {
            if (!closing) {
                val chapterHref = player.preparedChapterHref
                if (chapterHref != null) {
                    val position = buildPosition(chapterHref, player.chapterPositionMs())
                    val audioFile = player.currentAudioFile()
                    scope.launch(NonCancellable) {
                        positionSaver?.save(position, HeadlessSaveReason.Pause, audioFile)
                    }
                }
            }
        }
        // Set up chapter completion callback for auto-play of next chapter
        player.onChapterCompleted = {
            Log.d(TAG, "HeadlessSession: Chapter completed, auto-playing next chapter")
            scope.launch {
                // Save position before moving to next chapter
                saveCurrentPosition(HeadlessSaveReason.ChapterEnd)
                // Skip to next chapter with audio
                skipToNextChapter()
            }
        }
    }

    /**
     * Starts playback from the initial position.
     */
    suspend fun play(startPlaying: Boolean = true) {
        Log.d(TAG, "HeadlessSession: play() bookUuid=$bookUuid")

        val chapterHref = currentChapterHref
            ?: smilLoadingManager.findChapterWithAudio(
                publication.publication.readingOrder.firstOrNull()?.href?.toString() ?: ""
            )
            ?: run {
                Log.e(TAG, "HeadlessSession: No chapter with audio found")
                return
            }

        currentChapterHref = chapterHref
        player.play(
            chapterHref = Url(chapterHref),
            initialPositionMs = initialPositionMs,
            savedFile = initialAudioFile,
            progression = initialProgression,
            startPlaying = startPlaying,
        )

        if (!closing && player.preparedChapterHref != null) startPositionSaving()
    }

    fun pause() {
        player.pause()
    }

    fun resume() {
        Log.d(TAG, "HeadlessSession: resume()")
        player.resume()
    }

    fun seekForward() {
        player.seekForward()
    }

    fun seekBackward() {
        player.seekBackward()
    }

    /**
     * Skips to the next chapter with audio.
     */
    suspend fun skipToNextChapter() {
        val current = currentChapterHref ?: return
        val next = smilLoadingManager.findNextChapterWithAudio(current)
        if (next != null) {
            Log.d(TAG, "HeadlessSession: skipToNextChapter() -> $next")
            currentChapterHref = next
            player.play(chapterHref = Url(next), initialPositionMs = null)
        } else {
            Log.d(TAG, "HeadlessSession: No next chapter with audio")
        }
    }

    /**
     * Skips to the previous chapter with audio.
     */
    suspend fun skipToPreviousChapter() {
        val current = currentChapterHref ?: return
        val readingOrder = publication.publication.readingOrder.map { it.href.toString() }
        val currentIndex = readingOrder.indexOf(current)

        if (currentIndex <= 0) {
            Log.d(TAG, "HeadlessSession: Already at first chapter")
            return
        }

        // Search backwards for a chapter with audio
        for (i in (currentIndex - 1) downTo 0) {
            val candidate = readingOrder[i]
            val hasAudio = smilLoadingManager.findChapterWithAudio(candidate) == candidate
            if (hasAudio) {
                Log.d(TAG, "HeadlessSession: skipToPreviousChapter() -> $candidate")
                currentChapterHref = candidate
                player.play(chapterHref = Url(candidate), initialPositionMs = null)
                return
            }
        }
        Log.d(TAG, "HeadlessSession: No previous chapter with audio")
    }

    private fun startPositionSaving() {
        positionSaveJob?.cancel()
        positionSaveJob = scope.launch {
            while (isActive) {
                delay(positionSaveIntervalMs)
                if (exoPlayer.isPlaying) {
                    saveCurrentPosition(HeadlessSaveReason.Periodic)
                }
            }
        }
    }

    private suspend fun saveCurrentPosition(reason: HeadlessSaveReason) {
        val chapterHref = player.preparedChapterHref ?: return
        // Chapter time, as the app stores it (QA-BUG-0261).
        val audioPositionMs = player.chapterPositionMs()

        positionSaver?.save(buildPosition(chapterHref, audioPositionMs), reason, player.currentAudioFile())
    }

    private fun buildPosition(
        chapterHref: String,
        audioPositionMs: Long,
    ): PositionDomainModel {
        val now = Clock.System.now().toString()
        val readingOrder = publication.publication.readingOrder.map { link -> link.href.toString() }
        return PositionDomainModel(
            bookUuid = bookUuid,
            serverId = serverId,
            timestamp = nowMillis(),
            createdAt = null,
            updatedAt = now,
            locatorHref = chapterHref,
            locatorType = "application/xhtml+xml",
            locatorTitle = null,
            locatorTarget = null,
            audioTimestampMs = audioPositionMs,
            // The chapter's place in the reading order: with the offset, the sync rule can tell
            // further from behind (docs/position-ask-backward-spec.md, examples 16 and 17).
            chapterIndex = readingOrder.indexOf(chapterHref).takeIf { index -> index >= 0 },
            progression = null,
            totalChapters = readingOrder.size,
            // The player holds one chapter's audio, so its duration isn't the book's length,
            // and audioTimestampMs is the offset in that chapter's audio (with its href).
            // shortcut: no book time or percent (the session never loads every chapter's audio length), add them if it does.
            totalDurationMs = null,
            totalProgression = null,
            position = null,
        )
    }

    /** Raw Media3 Stop keeps the prepared tracks. The same session must serve the next Play. */
    internal fun checkpointOnStop(): Boolean {
        val chapter = player.preparedChapterHref ?: return false
        val position = buildPosition(chapter, player.chapterPositionMs())
        val file = player.currentAudioFile()
        scope.launch(NonCancellable) {
            positionSaver?.save(position, HeadlessSaveReason.Pause, file)
        }
        return true
    }

    internal suspend fun closeAndAwaitSave() {
        close()
        finalSave.await()
    }

    override fun close() {
        if (closing) return
        closing = true
        Log.d(TAG, "HeadlessSession: close()")
        val finalPosition = player.preparedChapterHref?.let { chapterHref ->
            val audioPositionMs = player.chapterPositionMs()
            buildPosition(chapterHref, audioPositionMs)
        }
        // Capture the file before releasing the player.
        val finalAudioFile = finalPosition?.let { player.currentAudioFile() }
        // Save final position and request an urgent application-scoped flush.
        scope.launch(NonCancellable) {
            try {
                finalPosition?.let { position ->
                    positionSaver?.save(position, HeadlessSaveReason.Close, finalAudioFile)
                }
            } finally {
                // A replacement only needs the local checkpoint, not its network flush.
                finalSave.complete(Unit)
            }
            routineSyncScheduler.close()
            if (finalPosition != null && positionSaver != null) {
                syncNowUseCase(
                    SyncRequest(
                        reason = SyncTriggerReason.READER_CHECKPOINT,
                        scope = SyncScope.Books(setOf(bookUuid)),
                        urgency = SyncUrgency.URGENT,
                    ),
                )
            }
            scope.cancel()
        }
        positionSaveJob?.cancel()
        player.release()
    }
}
