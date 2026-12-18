@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package com.retro99.reader.ui.tts

import kotlin.native.Platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSUserDefaults
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * Debug-only check behind the `-ParrotKokoroSelfTest <pack dir>` launch argument (iOSApp.swift):
 * loads Kokoro from an unpacked pack and synthesizes a fixed sentence twice (cold, then warm).
 */
object IosKokoroSelfTest {

    /** Called at launch in debug builds (iOSApp.swift); prints the report to the console. */
    fun runIfRequested() {
        // QA-BUG-0280: a Release build never runs it, and its launch argument names leave the binary.
        if (!Platform.isDebugBinary) return
        val packDir = NSUserDefaults.standardUserDefaults.stringForKey("ParrotKokoroSelfTest") ?: return
        println("KokoroSelfTest: starting")
        MainScope().launch { println(withContext(Dispatchers.IO) { run(packDir) }) }
    }

    suspend fun run(packDir: String): String {
        val synthesizer = IosKokoroSynthesizer()
        val lines = mutableListOf("KokoroSelfTest packDir=$packDir")
        try {
            val loadStart = TimeSource.Monotonic.markNow()
            synthesizer.load(packDir)
            lines += "load+warmup ms=${loadStart.elapsedNow().inWholeMilliseconds}"
            for ((label, voiceId) in listOf("cold" to null, "warm" to "kokoro:3", "gb" to "kokoro:21")) {
                val start = TimeSource.Monotonic.markNow()
                val audio = synthesizer.synthesize(SENTENCE, voiceId, 1f)
                val ms = start.elapsedNow().inWholeMilliseconds
                val peak = audio.samples.maxOfOrNull { abs(it) } ?: 0f
                lines += "$label voice=${voiceId ?: "default"} generate ms=$ms sampleRate=${audio.sampleRate} " +
                    "samples=${audio.samples.size} durationMs=${audio.durationMs} peak=$peak " +
                    "r=${if (audio.durationMs > 0) ms.toDouble() / audio.durationMs else -1.0}"
            }
            lines += "KokoroSelfTest OK"
        } catch (error: Exception) {
            lines += "KokoroSelfTest FAILED: ${error.message}"
        } finally {
            synthesizer.release()
        }
        return lines.joinToString("\n")
    }

    private const val SENTENCE =
        "The parrot read the whole chapter aloud, and nobody in the library minded at all."
}
