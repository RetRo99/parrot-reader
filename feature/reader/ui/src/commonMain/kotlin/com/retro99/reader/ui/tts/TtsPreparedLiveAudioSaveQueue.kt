package com.retro99.reader.ui.tts

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** One active encode plus a fixed waiting bound; offers never wait behind disk work. */
internal class TtsPreparedLiveAudioSaveQueue(
    scope: CoroutineScope,
    private val cache: TtsAudioCacheStore,
    private val writes: TtsPreparedChapterWriteCoordinator = TtsPreparedChapterWriteCoordinator(),
    /** RA-51: whether the save's book is still on the device; throws when that cannot be read. */
    private val bookOnDevice: suspend (PreparedChapterId) -> Boolean = { true },
    private val save: suspend (
        TtsPreparedLiveAudioSave,
        isCurrent: () -> Boolean,
        writeIfCurrent: (() -> Unit) -> Boolean,
    ) -> Unit,
) {
    private data class Entry(
        val save: TtsPreparedLiveAudioSave,
        val generation: Long,
        val writeToken: TtsPreparedChapterWriteCoordinator.Token,
    ) {
        val released = atomic(false)
    }

    private val lock = SynchronizedObject()
    private var enabled = true
    private var generation = 0L
    private val channel = Channel<Entry>(WAITING_CAPACITY)
    private val worker = scope.launch {
        for (entry in channel) {
            try {
                val current = isCurrent(entry.generation)
                val onDevice = current && stillOnDevice(entry.save.id)
                if (!(current && onDevice)) TtsTrace.log("save.skip", "idx" to entry.save.sentenceIndex, "why" to if (!current) "generation" else "book-not-on-device")
                if (current && onDevice) {
                    save(
                        entry.save,
                        { isCurrent(entry) },
                        { write ->
                            // Checked, not held: holding the lock across the write made offers wait (review 5.3).
                            isCurrent(entry.generation) && writes.runIfCurrent(entry.save.id, entry.writeToken, write)
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // One bad encode must not stop later sentences from being saved.
            } finally {
                entry.release()
            }
        }
    }

    /** True only when admitted; a full queue drops the new save and immediately unpins it. */
    fun tryEnqueue(
        save: TtsPreparedLiveAudioSave,
        writeToken: TtsPreparedChapterWriteCoordinator.Token = writes.token(save.id),
    ): Boolean = synchronized(lock) {
        if (!enabled || !writes.isCurrent(save.id, writeToken)) return false
        try {
            cache.pin(save.wav)
        } catch (_: Exception) {
            return false
        }
        val entry = Entry(save, generation, writeToken)
        if (channel.trySend(entry).isSuccess) return true
        entry.release()
        false
    }

    fun setEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (this.enabled == enabled) return@synchronized
            this.enabled = enabled
            generation++
            if (!enabled) dropWaiting()
        }
    }

    /** Discards work captured with voice settings that are no longer current. */
    fun invalidate() {
        synchronized(lock) {
            generation++
            dropWaiting()
        }
    }

    fun close() {
        channel.close()
        while (true) {
            val entry = channel.tryReceive().getOrNull() ?: break
            entry.release()
        }
        worker.cancel()
    }

    private fun Entry.release() {
        if (released.compareAndSet(false, true)) cache.unpin(save.wav)
    }

    private fun dropWaiting() {
        while (true) {
            val entry = channel.tryReceive().getOrNull() ?: break
            entry.release()
        }
    }

    private fun isCurrent(entry: Entry) = synchronized(lock) {
        enabled && generation == entry.generation && writes.isCurrent(entry.save.id, entry.writeToken)
    }

    /**
     * RA-51: asked after the save's token was taken. A delete before then has
     * already taken the book off the device; one after it bumps the book generation, so the
     * write is skipped. An unreadable answer keeps the save, as the app-start sweep keeps rows.
     */
    private suspend fun stillOnDevice(id: PreparedChapterId): Boolean = try {
        bookOnDevice(id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        true
    }

    private fun isCurrent(expected: Long) = synchronized(lock) { enabled && generation == expected }

    private companion object {
        const val WAITING_CAPACITY = 8
    }
}
