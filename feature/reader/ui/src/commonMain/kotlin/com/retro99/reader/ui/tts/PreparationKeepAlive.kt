package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What keeps the app working while chapters asked for by hand are prepared, and shows their
 * progress. Android: the foreground service and its notification. The shared queue drives it
 * through [PreparationKeepAliveWatch]; nothing here knows about a platform.
 */
interface PreparationKeepAlive {
    /** The queue took a chapter asked for by hand. Called for each one; throws when it cannot start. */
    fun start()

    /** The preparation moved while there is still work: a sentence done, the next chapter, a result. */
    fun update(state: TtsChapterPreparationState)

    /** Nothing left to keep alive for. [state] is the last one, so a finished chapter can still be told. */
    fun stop(state: TtsChapterPreparationState)
}

/**
 * Starts [keepAlive] and follows the preparation and the queue until neither has work. A job
 * that has been queued but not yet claimed is work: stopping for it being "not running" is
 * what Android answered with "Stop FGS timeout". The decision is [chapterPreparationServiceShouldStop].
 */
internal class PreparationKeepAliveWatch(
    private val keepAlive: PreparationKeepAlive,
    private val state: Flow<TtsChapterPreparationState>,
    private val hasQueuedWork: Flow<Boolean>,
    private val scope: CoroutineScope,
) {
    private val lock = SynchronizedObject()
    private var watch: Job? = null

    fun start() {
        try {
            keepAlive.start()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.withTag(TAG).e(error) { "Failed to start chapter preparation keep-alive" }
            // Whatever start took (Android's wake lock) goes again, unless a watch still holds it.
            if (synchronized(lock) { watch?.isActive != true }) keepAlive.stop(TtsChapterPreparationState.Idle)
            return
        }
        synchronized(lock) {
            if (watch?.isActive == true) return
            watch = scope.launch { follow() }
        }
    }

    /**
     * At app start or a reader session: a queue left by hand before the app was killed carries on,
     * so it gets its notification back now, not only on the next request. Automatic work is not
     * counted by [hasQueuedWork], so the while-charging work stays without one.
     */
    fun startIfQueued() {
        scope.launch {
            val queued = try {
                hasQueuedWork.first()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // No profile yet: the next resume() asks again.
                Logger.withTag(TAG).i { "The queue is not ready to read yet: ${error::class.simpleName}" }
                false
            }
            if (queued) start()
        }
    }

    private suspend fun follow() {
        try {
            combine(state, hasQueuedWork) { state, hasWork -> state to hasWork }.first { (state, hasWork) ->
                chapterPreparationServiceShouldStop(state, hasWork).also { stop ->
                    if (stop) keepAlive.stop(state) else keepAlive.update(state)
                }
            }
        } catch (cancelled: CancellationException) {
            // A cancelled watch releases too, or the wake lock waits for its timeout.
            keepAlive.stop(TtsChapterPreparationState.Idle)
            throw cancelled
        } catch (error: Exception) {
            Logger.withTag(TAG).e(error) { "Lost the chapter preparation state" }
            keepAlive.stop(TtsChapterPreparationState.Idle)
        }
    }

    private companion object {
        const val TAG = "PreparationKeepAlive"
    }
}
