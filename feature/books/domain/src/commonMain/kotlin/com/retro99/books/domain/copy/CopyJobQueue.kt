package com.retro99.books.domain.copy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import kotlin.concurrent.Volatile
import org.koin.core.annotation.Single

/** One copy runs at a time across every target, in the order they were launched: each runner runs its jobs through [launch]. */
@Single
class CopyJobQueue(
    @Provided private val keepAlive: CopyKeepAlive?,
) {
    /** The end of the copy launched last: the next one starts after it, in the order [launch] was called (QA-BUG-0463). */
    private val tail = MutableStateFlow<Job>(Job().apply { complete() })

    private val queued = MutableStateFlow<List<CopyRequest>>(emptyList())

    /** The copies queued or running, in the order they were queued. */
    val pending: StateFlow<List<CopyRequest>> = queued.asStateFlow()

    /**
     * One copy from [launch] until it ends. [life] is what the runner holds (cancel, still active);
     * each start runs [block] as a child of it, so a copy stopped by [keepAliveLost] can start again.
     */
    private inner class Copy(val job: CopyJob, val scope: CoroutineScope, val block: suspend () -> Unit) {
        val life = SupervisorJob(scope.coroutineContext[Job])
        @Volatile var attempt: Attempt? = null
    }

    /** One start of a copy. [stopping] is its own (Q1): an old attempt ending late can't end a newer one's copy. */
    private class Attempt {
        @Volatile var stopping = false
        @Volatile var job: Job? = null
    }

    /** Whether Parrot is in front, and the copies held until it is: one value, so a check and a hold are one step (E1). */
    private data class Gate(val inFront: Boolean = false, val held: List<Copy> = emptyList())

    private val gate = MutableStateFlow(Gate())
    private val running = MutableStateFlow<List<Copy>>(emptyList())

    /** The ids of the held copies: their rows say "Waiting to copy" (E2). */
    val held: Flow<Set<String>> = gate.map { gate -> gate.held.map { copy -> copy.job.jobId }.toSet() }.distinctUntilChanged()

    /**
     * Runs [block] for [job] in [scope] once no other copy holds [lock]. The job is in [pending]
     * from its start until it ends, however it ends (done, failed, cancelled, sign-out).
     * Where a keep-alive exists (Android) a copy starts only while Parrot is in front and the
     * keep-alive was taken; otherwise it is held, its row left as it is, until [setInFront].
     * The returned job is the copy's: active from now until the copy ends or is cancelled.
     */
    fun launch(scope: CoroutineScope, job: CopyJob, block: suspend () -> Unit): Job {
        val copy = Copy(job, scope, block)
        copy.life.invokeOnCompletion {
            running.update { copies -> copies - copy }
            queued.update { requests -> requests - job.request }
            gate.update { gate -> gate.copy(held = gate.held - copy) }
        }
        begin(copy)
        return copy.life
    }

    /** Whether Parrot is in front now (Android: an Activity is started). In front, the held copies start. */
    fun setInFront(inFront: Boolean) {
        val before = gate.getAndUpdate { gate -> if (inFront) Gate(inFront = true) else gate.copy(inFront = false) }
        if (inFront) before.held.forEach { copy -> if (!copy.life.isCompleted) begin(copy) }
    }

    /**
     * The keep-alive was taken but Android took it back (E3: startForeground refused). The copies
     * queued or running stop, as a killed process stops them (rows, upload addresses and staged
     * files stay), and are held until Parrot is next in front.
     */
    fun keepAliveLost() {
        val stopped = running.getAndUpdate { emptyList() }
        stopped.forEach { copy ->
            copy.attempt?.let { attempt ->
                attempt.stopping = true
                attempt.job?.cancel()
            }
            queued.update { requests -> requests - copy.job.request }
        }
        hold(stopped)
    }

    private fun begin(copy: Copy) {
        if (keepAlive != null) {
            // E1: "not in front" read and the hold in the same step as setInFront's swap.
            val now = gate.updateAndGet { gate -> if (gate.inFront) gate else gate.copy(held = gate.held + copy) }
            if (!now.inFront) return
        }
        // Q2: running from here, so a loss while the keep-alive starts reaches this copy too.
        val attempt = Attempt()
        copy.attempt = attempt
        running.update { copies -> copies + copy }
        // The keep-alive is asked when the queue gets its first copy; the ones behind it run under it.
        val first = queued.getAndUpdate { requests -> requests + copy.job.request }.isEmpty()
        if (first && keepAlive != null && !keepAlive.start()) {
            // E3: refused, also with Parrot in front: tried again the next time Parrot comes to the front.
            queued.update { requests -> requests - copy.job.request }
            // A loss during start() already held it.
            if (running.getAndUpdate { copies -> copies - copy }.contains(copy)) hold(listOf(copy))
            return
        }
        // Q3: the copy's life as the parent, without passing a Job to launch.
        // A turn per start, taken here in call order: threads racing for a Mutex let a later copy go first.
        val turn = Job()
        val before = tail.getAndUpdate { turn }
        val job = CoroutineScope(copy.scope.coroutineContext + copy.life)
            .launch(start = CoroutineStart.LAZY) { before.join(); copy.block() }
        attempt.job = job
        job.invokeOnCompletion { turn.complete(); if (!attempt.stopping) copy.life.complete() }
        if (attempt.stopping) job.cancel() else job.start()
    }

    private fun hold(copies: List<Copy>) {
        if (copies.isNotEmpty()) gate.update { gate -> gate.copy(held = gate.held + (copies - gate.held.toSet())) }
    }
}

/**
 * Asks the platform to keep Parrot running while a copy is queued or running (Android: a
 * foreground service). [start] is called when the queue gets its first copy; the platform then
 * follows [CopyJobQueue.pending] and lets go when it is empty. Only Android binds one.
 */
interface CopyKeepAlive {
    /** False when the platform refused (Android: a service start from the background). */
    fun start(): Boolean
}
