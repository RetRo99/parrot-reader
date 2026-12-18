package com.retro99.reader.ui.tts

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One tab holds one neural model (Kokoro about 0.9 GB, Supertonic about 0.75 GB in a browser):
 * every load, close, delete and sentence of the web's voices runs under this one lock, and a load
 * first closes, and waits for, whichever other engine may hold sessions. Reading and preview alike
 * go through it, so no caller can load a second model. Used by the web (WebNeuralVoice); common so
 * a host test reaches it.
 */
class OneNeuralModel {
    interface Engine {
        /** Frees the engine's sessions (always safe to call); run under the lock, never cut short. */
        suspend fun close()
    }

    private val mutex = Mutex()

    /** The engine that may hold sessions: loaded, or its open was cut short and may still be going. */
    private var open: Engine? = null

    /** Loads, closes and deletes queued or running. */
    private var switching = 0

    /** Nothing queued that would load or close an engine: what an engine says about itself holds. */
    val isSettled: Boolean get() = switching == 0

    /** One sentence (or anything that uses the loaded engine). */
    suspend fun <T> sentence(block: suspend () -> T): T = mutex.withLock { block() }

    /** Closes any other engine, then [open]s [engine]. */
    suspend fun load(engine: Engine, open: suspend () -> Boolean): Boolean = switch {
        this.open?.takeIf { it !== engine }?.let { closeNow(it) }
        currentCoroutineContext().ensureActive() // the caller gave up during the close: nothing is opened
        this.open = engine
        open()
    }

    /** Closes whichever engine is loaded (the browser voice was chosen). */
    suspend fun closeAny() = switch { open?.let { closeNow(it) } }

    /** Closes [engine] and deletes its pack; once begun it finishes, so a closed engine never keeps its pack. */
    suspend fun remove(engine: Engine, deletePack: suspend () -> Long): Long = withContext(NonCancellable) {
        switch { closeNow(engine) }
        deletePack()
    }

    private suspend fun closeNow(engine: Engine) {
        withContext(NonCancellable) { engine.close() }
        if (open === engine) open = null
    }

    private suspend fun <T> switch(block: suspend () -> T): T {
        switching++
        try {
            return mutex.withLock { block() }
        } finally {
            switching--
        }
    }
}
