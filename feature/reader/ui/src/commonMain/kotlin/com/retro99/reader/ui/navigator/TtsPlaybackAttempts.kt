package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsPlaybackStartException
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.neuralVoicePackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal data class TtsPlaybackAttempt(
    val correlationId: String,
    val action: TtsPlaybackAction,
    val isRetry: Boolean,
    val startedAtMs: Long,
    /** Home's Listen request that asked for this start (its hidden reader), null for the user's own (round 7). */
    val owner: Long? = null,
)

/**
 * One read-aloud start at a time: the `Attempted` event, exactly one terminal outcome, the
 * pending flag, the bounded start deadline — and the decision a voice, speed or pitch
 * change makes while a session is loaded.
 *
 * Separate from [AndroidTtsController] so it can be tested: the controller takes fifteen
 * dependencies, most of them concrete Android classes, while this takes the read-aloud
 * engine (which a host test can build behind its player seam) and a scope.
 */
@OptIn(ExperimentalUuidApi::class)
internal class TtsPlaybackAttempts(
    private val scope: CoroutineScope,
    startupTimeoutMs: Long,
    private val engine: TtsReadAloudEngine,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val synthesizer: TtsSynthesizer? = null,
    private val selectedVoiceId: () -> String? = { null },
    /** Restarts the given sentence with the settings in force right now. */
    private val restartAtIndex: suspend (Int) -> Unit,
    /** True while something other than an attempt (the closed reader's keeper) carries the chapter hand-over on. */
    private val handOverCarriedOn: () -> Boolean = { false },
    /** Runs a start as the reader itself (iPhone: its own previous neural engine may be let go of when it switches voice). */
    private val asReader: suspend (TtsPlaybackAction, suspend () -> TtsPlaybackFailureReason?) -> TtsPlaybackFailureReason? = { _, start -> start() },
    /** iPhone's memory guard: a refused warm-up that turned the voice in force into another (the system voice) reads on in it. Elsewhere false. */
    private val readsOnAfterRefusedWarmUp: () -> Boolean = { false },
    /** A start ended without sound: failed ([failed] true) or cancelled by the user. Not called for a start another one replaced. */
    private val onStartAbandoned: (failed: Boolean) -> Unit = {},
    /** Who is asking for the start being made right now: the Listen request id inside the hidden reader's call, else null. */
    private val callerOwner: () -> Long? = { null },
) {

    private val _operations = MutableSharedFlow<TtsPlaybackOperation>(extraBufferCapacity = 8)
    val operations: SharedFlow<TtsPlaybackOperation> = _operations.asSharedFlow()

    private val startPending = MutableStateFlow(false)
    val isStartPending: StateFlow<Boolean> = startPending.asStateFlow()

    private var active: TtsPlaybackAttempt? = null
    private var previousAttemptFailed = false

    /**
     * Sentence a voice, speed or pitch change was made on while narration was paused. The
     * next play press restarts it rather than resuming audio made with the old setting.
     */
    private var pausedSettingsChangeIndex: Int? = null

    private val lifecycle = TtsPlaybackOperationLifecycle(
        scope = scope,
        startupTimeoutMs = startupTimeoutMs,
        onStartupTimeout = {
            active?.let { attempt ->
                finishFailed(
                    attempt = attempt,
                    reasonCode = TtsPlaybackFailureReason.START_TIMEOUT,
                    error = IllegalStateException(
                        "TTS playback did not become active within the startup deadline",
                    ),
                )
            }
        },
    )

    init {
        scope.launch {
            engine.isPlaying.collect { isPlaying ->
                if (isPlaying) onEngineStartedPlaying()
            }
        }
        scope.launch {
            engine.playbackFailures.collect(::onEngineFailure)
        }
    }

    /** Starts one tracked playback operation, or does nothing if one is already running. */
    fun request(
        action: TtsPlaybackAction,
        onAccepted: (String) -> Unit = {},
        start: suspend (TtsPlaybackAttempt) -> TtsPlaybackFailureReason?,
    ) {
        val attempt = begin(action, onAccepted) ?: return
        lifecycle.launchRequest {
            try {
                // Chapter start, settings-change restart (a voice pick), resume: every load an attempt makes is the reader's.
                when (val reason = asReader(attempt.action) { start(attempt) }) {
                    null -> awaitStart(attempt)
                    TtsPlaybackFailureReason.PERMISSION_DENIED,
                    TtsPlaybackFailureReason.OPERATION_CANCELLED ->
                        finishCancelled(attempt, reason)

                    else -> finishFailed(attempt, reason, error = null)
                }
            } catch (error: CancellationException) {
                finishCancelled(attempt, TtsPlaybackFailureReason.OPERATION_CANCELLED)
                throw error
            } catch (error: Exception) {
                val reason = (error as? TtsPlaybackStartException)?.reasonCode
                    ?: TtsPlaybackFailureReason.UNEXPECTED_ERROR
                finishFailed(attempt, reason, error)
            }
        }
    }

    /**
     * A double tap on a sentence while a start is still loading: that start ends (cancelled, with no abandoned call, for the
     * tap that replaces it is not the user giving up) and the new one begins.
     */
    fun requestReplacing(
        action: TtsPlaybackAction,
        onAccepted: (String) -> Unit,
        start: suspend (TtsPlaybackAttempt) -> TtsPlaybackFailureReason?,
    ) {
        active?.let { attempt ->
            // Finished first: stopping the voice ends the request, and that would end the attempt itself, as the user's cancel.
            finishCancelled(attempt, TtsPlaybackFailureReason.OPERATION_CANCELLED, notify = false)
            engine.pauseAbandoningStart()
            lifecycle.cancelPendingRequest()
        }
        request(action, onAccepted, start)
    }

    /**
     * The play/pause button. A session waiting for its next sentence is a playing one: the
     * button pauses it, it does not try to start it again (TTS-F26).
     */
    fun onTogglePressed(
        resume: suspend (TtsPlaybackAttempt) -> TtsPlaybackFailureReason?,
        freshStart: suspend (TtsPlaybackAttempt) -> TtsPlaybackFailureReason?,
    ) {
        // A start on its way is reading too: the press does what the Pause it shows says (B2).
        if (active != null) {
            // Paused first: in the hand-over gap the pause holds it, and the attempt's end leaves it waiting for Play (F13c A).
            engine.pauseAbandoningStart()
            cancelActive()
            return
        }
        // Between a chapter's end and the next chapter's start nothing runs yet, but the hand-over is reading: the button says Pause and
        // holds it, it does not start a chapter (QA-BUG-1190).
        if (engine.isSessionRunning.value || (engine.isHandingOver && !engine.isHandOverPaused)) {
            engine.pause()
            return
        }
        onPlayPressed(resume, freshStart)
    }

    /**
     * The user pressed play with nothing playing: either the engine still holds a sentence
     * and resumes it, or playback starts fresh.
     */
    fun onPlayPressed(
        resume: suspend (TtsPlaybackAttempt) -> TtsPlaybackFailureReason?,
        freshStart: suspend (TtsPlaybackAttempt) -> TtsPlaybackFailureReason?,
    ) {
        // Only while the engine still holds that sentence: a chapter change stops it.
        val pausedIndex = pausedSettingsChangeIndex
            ?.takeIf { index -> index == engine.currentSentenceIndex }
        pausedSettingsChangeIndex = null
        val isResuming = engine.currentSentence.value != null
        request(if (isResuming) TtsPlaybackAction.RESUME else TtsPlaybackAction.CONTROLS) { attempt ->
            when {
                // The audio in the player was made with the old setting: synthesise the
                // paused sentence and everything after it again, never resume (TTS-F06).
                pausedIndex != null -> restart(attempt, pausedIndex)

                isResuming -> resume(attempt)
                else -> freshStart(attempt)
            }
        }
    }

    /** The voice, the speed or the pitch changed while a chapter is loaded. */
    fun onSettingsChanged() {
        val index = engine.currentSentenceIndex
        if (index < 0) return

        // isSessionRunning, not isPlaying: a restart in flight has already stopped the old
        // audio, and a slow voice leaves gaps between sentences where nothing is audible
        // although narration is running (TTS-F26).
        if (engine.isSessionRunning.value || isRestartActive) {
            // One more change supersedes the restart in flight: it ends as cancelled, and
            // the new one gets its own attempt and its own single terminal outcome.
            if (isRestartActive) cancelActive()
            request(TtsPlaybackAction.SETTINGS_CHANGE) { attempt ->
                restart(attempt, index)
            }
        } else {
            // The position is kept: the next play starts this same sentence, from its
            // start, with the new setting (TTS-F06). engine.stop() threw it away.
            pausedSettingsChangeIndex = index
        }
    }

    private val isRestartActive: Boolean
        get() = active?.action == TtsPlaybackAction.SETTINGS_CHANGE

    /**
     * Synthesises [index] again with the settings in force now, as a tracked start: the
     * deadline covers it and the engine labels its own failures with this attempt.
     */
    private suspend fun restart(
        attempt: TtsPlaybackAttempt,
        index: Int,
    ): TtsPlaybackFailureReason? {
        // Old audio cannot complete the new voice's attempt while its model is loading.
        engine.pause()
        prepareStart(attempt)
        engine.setPlaybackOperationCorrelationId(attempt.correlationId)
        restartAtIndex(index)
        return null
    }

    fun armStartupTimeout(attempt: TtsPlaybackAttempt) {
        if (active != attempt) return
        lifecycle.armStartupTimeout()
    }

    /** Shared by fresh starts, resumes and settings-change restarts. */
    suspend fun prepareStart(attempt: TtsPlaybackAttempt) {
        if (active != attempt) return
        val voiceId = selectedVoiceId()
        if (synthesizer != null && voiceId.neuralVoicePackage() != null) {
            // This timer is independent of the load coroutine: even a native load that
            // cannot cancel immediately gets exactly one failed outcome at the limit.
            lifecycle.armStartupTimeout(MODEL_LOAD_TIMEOUT_MS)
            // A voice whose pack is not on this device can still have prepared audio for the
            // chapter: the engine plays that and stops at the first sentence without it (plan 3.6).
            val notOnThisDevice = synthesizer.availableVoices().firstOrNull { voice -> voice.id == voiceId }?.needsDownload == true
            // A refusal that turned the voice in force into the system voice (iPhone: low memory, or the other voice busy) reads on in it.
            if (!synthesizer.warmUp(voiceId) && !notOnThisDevice && !(readsOnAfterRefusedWarmUp() && selectedVoiceId() != voiceId)) {
                throw TtsPlaybackStartException(TtsPlaybackFailureReason.SYNTHESIS_FAILED)
            }
            currentCoroutineContext().ensureActive()
            if (active != attempt) return
        }
        armStartupTimeout(attempt)
    }

    private fun onEngineStartedPlaying() {
        active?.let(::finishSucceeded)
    }

    private fun onEngineFailure(failure: TtsReadAloudEngine.PlaybackFailure) {
        val attempt = active
        if (attempt != null) {
            finishFailed(
                attempt = attempt,
                reasonCode = failure.reasonCode,
                error = failure.error,
            )
        } else {
            previousAttemptFailed = true
            _operations.tryEmit(
                TtsPlaybackOperation.Failed(
                    correlationId = failure.correlationId ?: Uuid.random().toString(),
                    action = TtsPlaybackAction.ACTIVE_PLAYBACK,
                    isRetry = false,
                    durationMs = 0L,
                    reasonCode = failure.reasonCode,
                    error = failure.error,
                ),
            )
        }
    }

    fun cancelActive() {
        pausedSettingsChangeIndex = null
        val attempt = active ?: return
        lifecycle.cancelPendingRequest()
        finishCancelled(attempt, TtsPlaybackFailureReason.OPERATION_CANCELLED)
    }

    private fun begin(action: TtsPlaybackAction, onAccepted: (String) -> Unit): TtsPlaybackAttempt? {
        if (active != null) return null
        pausedSettingsChangeIndex = null
        val attempt = TtsPlaybackAttempt(
            correlationId = Uuid.random().toString(),
            action = action,
            isRetry = previousAttemptFailed,
            startedAtMs = nowMs(),
            owner = callerOwner(),
        )
        active = attempt
        startPending.value = true
        onAccepted(attempt.correlationId)
        _operations.tryEmit(
            TtsPlaybackOperation.Attempted(
                correlationId = attempt.correlationId,
                action = attempt.action,
                isRetry = attempt.isRetry,
            ),
        )
        return attempt
    }

    private fun awaitStart(attempt: TtsPlaybackAttempt) {
        if (active != attempt) return
        if (engine.isPlaying.value) {
            finishSucceeded(attempt)
            return
        }
        // Paused while it was on its way (the media card in the hand-over): it waits for Play, no deadline (F13c A).
        if (engine.isHeldPaused) {
            finishCancelled(attempt, TtsPlaybackFailureReason.OPERATION_CANCELLED)
            return
        }
        if (lifecycle.hasStartupTimeout) return
        armStartupTimeout(attempt)
    }

    private fun finishSucceeded(attempt: TtsPlaybackAttempt) {
        if (active != attempt) return
        clear()
        previousAttemptFailed = false
        _operations.tryEmit(
            TtsPlaybackOperation.Succeeded(
                correlationId = attempt.correlationId,
                action = attempt.action,
                isRetry = attempt.isRetry,
                durationMs = elapsedSince(attempt.startedAtMs),
            ),
        )
    }

    private fun finishFailed(
        attempt: TtsPlaybackAttempt,
        reasonCode: TtsPlaybackFailureReason,
        error: Throwable?,
    ) {
        if (active != attempt) return
        lifecycle.cancelPendingRequest()
        // A slow start keeps the place: the next Play starts that sentence again (B2).
        if (reasonCode == TtsPlaybackFailureReason.START_TIMEOUT) engine.pauseAbandoningStart() else engine.stop()
        clear()
        previousAttemptFailed = true
        _operations.tryEmit(
            TtsPlaybackOperation.Failed(
                correlationId = attempt.correlationId,
                action = attempt.action,
                isRetry = attempt.isRetry,
                durationMs = elapsedSince(attempt.startedAtMs),
                reasonCode = reasonCode,
                error = error,
            ),
        )
        onStartAbandoned(true)
    }

    private fun finishCancelled(
        attempt: TtsPlaybackAttempt,
        reasonCode: TtsPlaybackFailureReason,
        notify: Boolean = true,
    ) {
        if (active != attempt) return
        clear()
        _operations.tryEmit(
            TtsPlaybackOperation.Cancelled(
                correlationId = attempt.correlationId,
                action = attempt.action,
                isRetry = attempt.isRetry,
                durationMs = elapsedSince(attempt.startedAtMs),
                reasonCode = reasonCode,
            ),
        )
        if (notify) onStartAbandoned(false)
    }

    private fun clear() {
        active = null
        lifecycle.cancelStartupTimeout()
        startPending.value = false
        endOrphanedHandOver()
    }

    /** The reader closes: the attempt in flight ends, and so does a hand-over nothing carries on, paused or not. */
    fun close() {
        cancelActive()
        endOrphanedHandOver(evenPaused = true)
    }

    // No attempt will start the next chapter now: the hand-over ends as a Stop would (F13b 1). One the user
    // paused waits for Play instead, while a reader is there to start it (F13c A).
    private fun endOrphanedHandOver(evenPaused: Boolean = false) {
        if (engine.isHandingOver && (evenPaused || !engine.isHandOverPaused) && !handOverCarriedOn()) engine.stop()
    }

    private fun elapsedSince(startedAtMs: Long): Long =
        (nowMs() - startedAtMs).coerceAtLeast(0L)

    private companion object {
        const val MODEL_LOAD_TIMEOUT_MS = 60_000L
    }
}
