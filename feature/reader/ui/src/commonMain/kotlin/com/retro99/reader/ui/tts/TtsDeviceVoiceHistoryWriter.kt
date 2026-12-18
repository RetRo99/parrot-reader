package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.database.api.tts.ListeningActivityRecorder
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Best-effort history persistence must never backpressure playback or retain an unbounded backlog. */
internal class TtsDeviceVoiceHistoryWriter(
    scope: CoroutineScope,
    record: suspend (TtsDeviceVoiceSentenceCompletion) -> Unit,
    /** Prepare activity, after the history row is saved; it swallows its own failures. */
    listening: ListeningActivityRecorder? = null,
    private val logFailure: (Throwable?) -> Unit = { error -> Logger.e(tag = TAG, throwable = error) { "Dropping finished-sentence history write" } },
) : AutoCloseable {
    private val writes = Channel<TtsDeviceVoiceSentenceCompletion>(CAPACITY)
    private val worker = scope.launch {
        for (completion in writes) {
            var persisted = false
            for (attempt in 0 until MAX_ATTEMPTS) {
                try {
                    record(completion)
                    persisted = true
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (attempt == MAX_ATTEMPTS - 1) logFailure(error)
                    else delay(RETRY_DELAY_MS)
                }
            }
            if (persisted) listening?.recordListening(completion)
        }
    }

    fun enqueue(completion: TtsDeviceVoiceSentenceCompletion): Boolean = writes.trySend(completion).isSuccess

    override fun close() {
        writes.close()
        worker.cancel()
    }

    private companion object {
        const val TAG = "TtsReadAloudEngine"
        const val CAPACITY = 16
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 1_000L
    }
}
