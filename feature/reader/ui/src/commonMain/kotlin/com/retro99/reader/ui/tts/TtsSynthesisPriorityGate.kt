package com.retro99.reader.ui.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One synthesis at a time; live first. A live request also preempts a running preparation
 * sentence (C3): that attempt is cancelled (the voices terminate their ONNX run on
 * cancellation) and runs again from the start once no live request is queued or running.
 */
internal class TtsSynthesisPriorityGate {
    private class Request(val preparation: Boolean) {
        val signal = CompletableDeferred<Unit>()
        var granted = false
        var attempt: Job? = null
        var preempted = false
    }
    private val mutex = Mutex()
    private var holder: Request? = null
    private val live = ArrayDeque<Request>()
    private val background = ArrayDeque<Request>()
    private val mutableLiveActive = MutableStateFlow(false)

    /** RA-37: live reading holds or waits for the gate, so preparing is slowed. */
    val liveActive: StateFlow<Boolean> = mutableLiveActive.asStateFlow()

    private fun refreshLive() {
        mutableLiveActive.value = live.isNotEmpty() || holder?.preparation == false
    }

    suspend fun <T> run(preparation: Boolean, block: suspend () -> T): T {
        while (true) {
            val request = Request(preparation)
            mutex.withLock {
                if (holder == null) grant(request)
                else if (preparation) background.addLast(request)
                else {
                    live.addLast(request)
                    holder?.takeIf { running -> running.preparation }?.let { running ->
                        running.preempted = true
                        running.attempt?.cancel()
                    }
                }
                refreshLive()
            }
            try {
                request.signal.await()
                if (!preparation) return block()
                var finished = false
                var value: T? = null
                coroutineScope {
                    val attempt = async { block() }
                    mutex.withLock { if (request.preempted) attempt.cancel() else request.attempt = attempt }
                    try {
                        value = attempt.await()
                        finished = true
                    } catch (cancelled: CancellationException) {
                        if (!request.preempted || !currentCoroutineContext().isActive) throw cancelled
                    }
                }
                @Suppress("UNCHECKED_CAST")
                if (finished) return value as T
            } finally {
                // Cancellation must remove a queued request or hand the granted permit on exactly once.
                withContext(NonCancellable) {
                    mutex.withLock {
                        if (request.granted) {
                            holder = null
                            (live.removeFirstOrNull() ?: background.removeFirstOrNull())?.let(::grant)
                        } else {
                            live.remove(request)
                            background.remove(request)
                        }
                        refreshLive()
                    }
                }
            }
        }
    }

    private fun grant(request: Request) {
        holder = request
        request.granted = true
        request.signal.complete(Unit)
    }
}
