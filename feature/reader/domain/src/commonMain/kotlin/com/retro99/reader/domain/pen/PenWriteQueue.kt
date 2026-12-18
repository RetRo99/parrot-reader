package com.retro99.reader.domain.pen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update

/**
 * Stores pen changes in order, off the caller's thread, with an acknowledgement ([flush]). A write that
 * fails is reported through [onError], kept, and tried again (on a timer that backs off and gives up after
 * [MAX_TIMER_RETRIES], on the next change, on every flush). Only the scope's own cancellation ends the worker.
 */
@OptIn(ExperimentalAtomicApi::class)
class PenWriteQueue(
    private val scope: CoroutineScope,
    private val apply: suspend (List<PenOp>) -> Unit,
    private val onError: (Throwable) -> Unit = {},
    private val retryDelayMs: Long = 1_000L,
) {
    private sealed interface Item {
        class Ops(val ops: List<PenOp>) : Item
        class Flush(val done: CompletableDeferred<Boolean>) : Item
        object Tick : Item
        object Closed : Item
    }

    private val items = Channel<Item>(Channel.UNLIMITED)

    // Touched only by the worker.
    private val backlog = ArrayDeque<Item.Ops>()
    private var tickPending = false
    private var failures = 0

    // Everything enqueued and not yet stored, readable from any thread.
    private val unstored = AtomicReference<List<Item.Ops>>(emptyList())
    private val worker: Job = scope.launch { run() }

    fun enqueue(ops: List<PenOp>) {
        if (ops.isEmpty()) return
        val item = Item.Ops(ops)
        unstored.update { it + item }
        items.trySend(item)
    }

    /** What was enqueued and is not stored yet, oldest first. */
    fun pending(): List<PenOp> = unstored.load().flatMap { it.ops }

    /** True when everything enqueued before the call is stored; false on timeout or while the store keeps failing. */
    suspend fun flush(timeoutMs: Long = 2_000L): Boolean = withTimeoutOrNull(timeoutMs) {
        val done = CompletableDeferred<Boolean>()
        if (items.trySend(Item.Flush(done)).isFailure) {
            worker.join()
            return@withTimeoutOrNull backlog.isEmpty()
        }
        done.await()
    } ?: false

    /** No more changes: what is queued is still written. */
    fun close() {
        items.close()
    }

    private suspend fun run() {
        val flushes = ArrayList<CompletableDeferred<Boolean>>()
        var closed = false
        while (!closed) {
            when (val item = items.receiveCatching().let { if (it.isClosed) Item.Closed else it.getOrThrow() }) {
                is Item.Ops -> { backlog.addLast(item); failures = 0 }
                is Item.Flush -> { flushes += item.done; failures = 0 }
                Item.Tick -> tickPending = false
                Item.Closed -> closed = true
            }
            // Everything already waiting goes in one go, so a burst of strokes is one trip to the store.
            while (true) {
                val next = items.tryReceive().getOrNull() ?: break
                when (next) {
                    is Item.Ops -> { backlog.addLast(next); failures = 0 }
                    is Item.Flush -> { flushes += next.done; failures = 0 }
                    Item.Tick -> tickPending = false
                    Item.Closed -> closed = true
                }
            }
            drain()
            if (closed) repeat(CLOSE_RETRIES) {
                if (backlog.isNotEmpty()) {
                    delay(retryDelayMs)
                    drain()
                }
            }
            flushes.forEach { it.complete(backlog.isEmpty()) }
            flushes.clear()
            if (closed && backlog.isNotEmpty()) onError(IllegalStateException("${backlog.size} pen changes could not be stored"))
            if (!closed && backlog.isNotEmpty() && !tickPending && failures <= MAX_TIMER_RETRIES) {
                tickPending = true
                val wait = retryDelayMs shl minOf(failures - 1, MAX_TIMER_RETRIES).coerceAtLeast(0)
                scope.launch {
                    delay(wait)
                    items.trySend(Item.Tick)
                }
            }
        }
    }

    private suspend fun drain() {
        while (backlog.isNotEmpty()) {
            val head = backlog.first()
            try {
                apply(head.ops)
                backlog.removeFirst()
                unstored.update { it - head }
            } catch (e: CancellationException) {
                // The scope ending ends the worker; a timeout inside the write is only a failed write.
                currentCoroutineContext().ensureActive()
                failures++
                if (e is TimeoutCancellationException) onError(e)
                return
            } catch (e: Exception) {
                failures++
                onError(e)
                return
            }
        }
        failures = 0
    }

    private companion object {
        const val CLOSE_RETRIES = 3
        const val MAX_TIMER_RETRIES = 8
    }
}
