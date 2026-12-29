package com.retro99.reader.ui.tts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class OwnVoiceEngine<T : Any>(
    private val scope: CoroutineScope,
    private val open: () -> T?,
    private val close: (T) -> Unit,
) {
    @Volatile private var model: T? = null
    private val mutex = Mutex()
    private var idleRelease: Job? = null

    fun isReady(): Boolean = model != null

    suspend fun prepare(): Boolean = isReady() || mutex.withLock { ensureLoaded() != null }

    suspend inline fun <R> withEngine(stopped: () -> Boolean, block: (T?) -> R): R? = mutex.withLock {
        if (stopped()) return@withLock null
        try {
            block(ensureLoaded())
        } finally {
            if (model != null) scheduleIdleRelease()
        }
    }

    suspend fun release() = mutex.withLock {
        idleRelease?.cancel()
        idleRelease = null
        closeModel()
    }

    private suspend fun ensureLoaded(): T? = model ?: withContext(Dispatchers.IO) { open().also { model = it } }

    private fun scheduleIdleRelease() {
        idleRelease?.cancel()
        idleRelease = scope.launch {
            delay(OWN_VOICE_IDLE_RELEASE_MS)
            mutex.withLock {
                ensureActive()
                idleRelease = null
                closeModel()
            }
        }
    }

    private fun closeModel() {
        val engine = model
        model = null
        engine?.let(close)
    }
}

internal const val OWN_VOICE_IDLE_RELEASE_MS = 120_000L
