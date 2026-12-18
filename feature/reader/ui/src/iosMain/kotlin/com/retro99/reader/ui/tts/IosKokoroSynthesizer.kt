@file:OptIn(ExperimentalAtomicApi::class)

package com.retro99.reader.ui.tts

import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

class KokoroAudio(val samples: FloatArray, val sampleRate: Int) {
    val durationMs: Long get() = if (sampleRate > 0) samples.size * 1_000L / sampleRate else 0L
}

class KokoroSynthesisException(message: String) : Exception(message)

/**
 * Kokoro on iPhone: the shared [KokoroOnnx] pipeline (misaki front end from lib/g2p) on
 * onnxruntime's C API ([openOnnxSession]), as Android's `KokoroOnnxSynthesizer` (R19; R8 ran
 * sherpa-onnx and espeak-ng). 4 threads, Heart by default, a warm-up after load.
 */
class IosKokoroSynthesizer(
    private val openEngine: (packDir: String) -> KokoroOnnx = { openKokoroOnnx(it.toPath()) },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val stopGeneration = AtomicInt(0)
    private var engine: KokoroOnnx? = null
    private var loadedPackDir: String? = null

    fun isReady(): Boolean = loadedPackDir != null

    /** Loads the pack at [packDir] (a no-op when it is already loaded) and warms the runtime. */
    suspend fun load(packDir: String) {
        mutex.withLock {
            if (loadedPackDir == packDir) return
            closeEngine()
            val loaded = withContext(dispatcher) {
                try {
                    openEngine(packDir)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw KokoroSynthesisException("Kokoro failed to load: ${error.message}")
                }
            }
            // Loads the American front end and the graph, so the first real sentence pays neither.
            withContext(dispatcher) {
                runCatching { loaded.generate(WARMUP_TEXT, KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false) }
            }
            engine = loaded
            loadedPackDir = packDir
        }
    }

    /** Throws [KokoroSynthesisException] on failure and CancellationException when stopped. */
    suspend fun synthesize(text: String, voiceId: String?, rate: Float): KokoroAudio {
        val job = currentCoroutineContext()[Job]
        val generation = stopGeneration.load()
        return mutex.withLock {
            val kokoro = engine ?: throw KokoroSynthesisException("Kokoro engine not loaded")
            val samples = withContext(dispatcher) {
                try {
                    kokoro.generate(
                        text = text,
                        speakerId = parseKokoroSpeakerId(voiceId),
                        speed = rate.coerceIn(TtsSpeechRate.MIN, TtsSpeechRate.MAX),
                        british = isBritishKokoroVoice(voiceId),
                    ) { job?.isActive == false || stopGeneration.load() != generation }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw KokoroSynthesisException(error.message ?: "Kokoro failed")
                }
            }
            currentCoroutineContext().ensureActive()
            if (samples == null || stopGeneration.load() != generation) {
                throw CancellationException("Kokoro synthesis stopped")
            }
            KokoroAudio(samples, kokoro.sampleRate)
        }
    }

    /** Stops the synthesis in progress, if any, at its next chunk. */
    fun stop() {
        stopGeneration.incrementAndFetch()
    }

    private val releaseCount = AtomicInt(0)

    /** How many times [release] has been called: a synthesis that sees it change was let go of underneath, not stopped. */
    val releases: Int get() = releaseCount.load()

    /** Stops any synthesis and frees the engine. */
    suspend fun release() {
        releaseCount.incrementAndFetch()
        stop()
        mutex.withLock { closeEngine() }
    }

    private fun closeEngine() {
        engine?.close()
        engine = null
        loadedPackDir = null
    }

    private companion object {
        const val WARMUP_TEXT = "a"
    }
}

/** Kokoro from an installed `kokoro-misaki` pack folder (model, voices, tokens and the front end's data). */
internal fun openKokoroOnnx(dir: Path, fs: FileSystem = FileSystem.SYSTEM, numThreads: Int = 4): KokoroOnnx {
    val session = openOnnxSession((dir / "model.int8.onnx").toString(), numThreads)
    return try {
        KokoroOnnx(
            session = session,
            voicesBin = fs.read(dir / "voices.bin") { readByteArray() },
            tokens = KokoroTokens(fs.read(dir / "tokens.txt") { readUtf8() }),
            loadG2p = { british -> KokoroG2p.load(dir, british, fs = fs) },
        )
    } catch (error: Throwable) {
        session.close()
        throw error
    }
}
