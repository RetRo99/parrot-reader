package com.retro99.reader.ui.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The one loaded [PiperOnnx] and the load that makes it; [open] gives the session for a model file. */
internal class PiperEngineHolder(private val open: (modelPath: String) -> OnnxSession) {

    @Volatile
    var engine: PiperOnnx? = null
        private set

    val loadMutex = Mutex()

    suspend fun load(modelPath: String, warmUp: Boolean = true, voiceJson: () -> String): PiperOnnx = loadMutex.withLock {
        engine?.let { existing -> return@withLock existing }
        // One block, so the session is stored in the same step that finishes the warm-up: a cancel (awaitReady's timeout
        // during the 13 s cold warm-up) lets the block end, and the engine stays stored for the retry instead of leaking.
        withContext(Dispatchers.IO) {
            val session = open(modelPath)
            try {
                val tts = PiperOnnx(session, voiceJson())
                if (warmUp) {
                    try {
                        tts.generate(PIPER_WARMUP_TEXT, 1f)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // a failed warm-up only costs the first sentence its start-up time
                    }
                }
                engine = tts
                tts
            } catch (error: Throwable) {
                session.close()
                throw error
            }
        }
    }

    fun close() {
        engine?.close()
        engine = null
    }
}

// A sentence as long as a book's, so the first real sentence does not pay for growing the runtime's memory.
internal const val PIPER_WARMUP_TEXT =
    "Dober dan, to je preizkus slovenskega glasu, ki bere knjige na glas v tem telefonu, brez povezave z internetom."
