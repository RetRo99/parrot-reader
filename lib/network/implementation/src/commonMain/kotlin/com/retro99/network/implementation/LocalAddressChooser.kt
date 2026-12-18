package com.retro99.network.implementation

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/**
 * Remembers, per server, whether its local address answered. A "yes" is kept [LOCAL_KEEP_MS], a "no"
 * [MAIN_KEEP_MS] (a "no" costs the next request one probe, so it is asked less often), a failed request
 * or a network change forgets it at once. One probe runs at a time per server; requests that arrive
 * meanwhile wait for its answer.
 */
internal class LocalAddressChooser(
    private val probe: suspend (serverId: String, local: String) -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class Entry(val local: String, val usable: Boolean, val at: Long)
    private class Slot { val mutex = Mutex(); var entry: Entry? = null }

    private val slots = mutableMapOf<String, Slot>()
    private val slotsLock = Mutex()
    private var generation = 0

    private suspend fun slot(serverId: String) = slotsLock.withLock { slots.getOrPut(serverId) { Slot() } }

    private fun Entry.fresh(local: String) =
        this.local == local && now() - at < if (usable) LOCAL_KEEP_MS else MAIN_KEEP_MS

    /** Whether to use [local] for [serverId] now: asks the server if the last answer is old or was for another address. */
    suspend fun useLocal(serverId: String, local: String): Boolean {
        val slot = slot(serverId)
        slot.entry?.takeIf { it.fresh(local) }?.let { return it.usable }
        return slot.mutex.withLock {
            slot.entry?.takeIf { it.fresh(local) }?.let { return@withLock it.usable }
            val startedIn = generation
            val answered = try { probe(serverId, local) } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Exception) { false }
            // A network change during the probe makes its answer about the old network.
            if (startedIn == generation) slot.entry = Entry(local, answered, now())
            answered
        }
    }

    /** The last answer for [serverId], without asking: null when there is none that is still fresh. */
    suspend fun remembered(serverId: String, local: String): Boolean? =
        slot(serverId).entry?.takeIf { it.fresh(local) }?.usable

    suspend fun failed(serverId: String) = slotsLock.withLock {
        slots[serverId]?.entry = null
    }

    /** Drops everything remembered about [serverId] (a server that was only being added). */
    suspend fun forget(serverId: String) = slotsLock.withLock {
        slots.remove(serverId)
        Unit
    }

    suspend fun forgetAll() = slotsLock.withLock {
        generation++
        slots.values.forEach { it.entry = null }
    }

    companion object {
        const val LOCAL_KEEP_MS = 5 * 60_000L
        const val MAIN_KEEP_MS = 2 * 60_000L
    }
}
