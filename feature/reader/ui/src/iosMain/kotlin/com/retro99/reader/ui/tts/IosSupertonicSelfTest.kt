@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.tts

import kotlin.native.Platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSUserDefaults
import kotlin.math.abs
import kotlin.time.TimeSource

/** Supertonic from an unpacked pack folder, on the shared [SupertonicOnnx] pipeline and onnxruntime. */
internal fun openSupertonicOnnx(dir: Path, fs: FileSystem = FileSystem.SYSTEM, numThreads: Int = 4): SupertonicOnnx {
    val sessions = mutableListOf<OnnxSession>()
    return try {
        listOf("duration_predictor", "text_encoder", "vector_estimator", "vocoder")
            .forEach { name -> sessions += openOnnxSession((dir / "$name.int8.onnx").toString(), numThreads) }
        SupertonicOnnx(
            durationPredictor = sessions[0],
            textEncoder = sessions[1],
            vectorEstimator = sessions[2],
            vocoder = sessions[3],
            ttsJson = fs.read(dir / "tts.json") { readUtf8() },
            unicodeIndexer = fs.read(dir / "unicode_indexer.bin") { readByteArray() },
            voiceStyle = fs.read(dir / "voice.bin") { readByteArray() },
        )
    } catch (error: Throwable) {
        sessions.forEach(OnnxSession::close)
        throw error
    }
}

/**
 * Debug-only check behind `-ParrotSupertonicSelfTest <pack dir>` (iOSApp.swift), as Kokoro's:
 * loads Supertonic and synthesizes the same fixed sentence cold, then warm. The iPhone has no
 * Supertonic voice in the app yet (R10); this proves the engine.
 */
object IosSupertonicSelfTest {

    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        val packDir = NSUserDefaults.standardUserDefaults.stringForKey("ParrotSupertonicSelfTest") ?: return
        println("SupertonicSelfTest: starting")
        MainScope().launch { println(withContext(Dispatchers.IO) { run(packDir) }) }
    }

    fun run(packDir: String): String {
        val lines = mutableListOf("SupertonicSelfTest packDir=$packDir")
        var engine: SupertonicOnnx? = null
        try {
            val loadStart = TimeSource.Monotonic.markNow()
            val tts = openSupertonicOnnx(packDir.toPath()).also { engine = it }
            tts.generate("a", 0, 1f, SUPERTONIC_GENERATION_STEPS)
            lines += "load+warmup ms=${loadStart.elapsedNow().inWholeMilliseconds} speakers=${tts.numSpeakers}"
            for (label in listOf("cold", "warm")) {
                val start = TimeSource.Monotonic.markNow()
                val samples = tts.generate(SENTENCE, 0, 1f, SUPERTONIC_GENERATION_STEPS) ?: error("cancelled")
                val ms = start.elapsedNow().inWholeMilliseconds
                val durationMs = samples.size * 1_000L / tts.sampleRate
                lines += "$label generate ms=$ms sampleRate=${tts.sampleRate} samples=${samples.size} " +
                    "durationMs=$durationMs peak=${samples.maxOfOrNull { abs(it) } ?: 0f} " +
                    "r=${if (durationMs > 0) ms.toDouble() / durationMs else -1.0}"
            }
            lines += "SupertonicSelfTest OK"
        } catch (error: Exception) {
            lines += "SupertonicSelfTest FAILED: ${error.message}"
        } finally {
            engine?.close()
        }
        return lines.joinToString("\n")
    }

    // As Android's SupertonicOnnxSynthesizer.
    private const val SENTENCE =
        "The parrot read the whole chapter aloud, and nobody in the library minded at all."
}
