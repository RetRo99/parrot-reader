package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext

/**
 * QA-BUG-2495: runs [follow] once the voice, speed or pitch has stopped changing for [settleMs], so a
 * speed slider being dragged restarts preparation once and not on every step. A change cancels only
 * the wait. Once [follow] has begun it runs to its end (it takes jobs out and asks them again, and a
 * cut between the two would lose them); a change meanwhile is followed by one more run after it.
 */
internal class PreparationVoiceFollower(
    private val scope: CoroutineScope,
    private val settleMs: Long,
    private val timeoutMs: Long = FOLLOW_TIMEOUT_MS,
    private val follow: suspend () -> Unit,
) {
    private val lock = SynchronizedObject()
    private var waiting: Job? = null
    private var running = false
    private var again = false

    fun changed() = synchronized(lock) {
        if (running) {
            again = true
            return@synchronized
        }
        waiting?.cancel()
        waiting = scope.launch {
            delay(settleMs)
            runFollow()
        }
    }

    private suspend fun runFollow() {
        synchronized(lock) {
            if (running) {
                again = true
                return
            }
            running = true
            again = false
        }
        withContext(NonCancellable) {
            try {
                do {
                    try {
                        withTimeout(timeoutMs) { follow() }
                    } catch (e: TimeoutCancellationException) {
                        Logger.withTag("TtsChapterPreparation").w(e) { "Following the voice change timed out after $timeoutMs ms" }
                    } catch (e: Exception) {
                        Logger.withTag("TtsChapterPreparation").e(e) { "Following the voice change failed" }
                    }
                    // deciding to stop and clearing `running` is one step, so a change cannot slip in between
                    val repeat = synchronized(lock) {
                        val go = again && scope.isActive
                        again = false
                        if (!go) running = false
                        go
                    }
                } while (repeat)
            } finally {
                synchronized(lock) { running = false } // an Error out of follow() must not leave it dead either
            }
        }
    }

    private companion object {
        const val FOLLOW_TIMEOUT_MS = 30_000L
    }
}
