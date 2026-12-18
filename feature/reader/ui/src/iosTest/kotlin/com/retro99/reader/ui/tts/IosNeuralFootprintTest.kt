@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.posix.getenv
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The app's footprint around the real models, printed as `FOOTPRINT ...` lines (read them from the
 * test report's output; the figures are in the run's NOTES.md). The Mac's packs are used as in
 * [IosNeuralPackSynthesisTest] and the test passes without running when they are not there.
 */
class IosNeuralFootprintTest {

    private val home = getenv("SIMULATOR_HOST_HOME")?.toKString()?.toPath()
    private val fs = FileSystem.SYSTEM
    private val probe = IosMemoryProbe
    private val sentences = listOf(
        "Hello from the parrot.",
        "It was a bright cold day in April, and the clocks were striking thirteen.",
        "Call me Ishmael. Some years ago, never mind how long precisely, I thought I would sail about a little.",
    )

    /** QA-BUG-0264: the footprint once a stage's objects are unreachable and the Kotlin heap is collected, as release() leaves it. */
    private fun markAfterRelief(label: String) {
        collectAfterRelease()
        println("FOOTPRINT $label after GC.collect: footprint=${probe.footprintBytes()?.div(MB)} MB")
    }

    private fun mark(label: String) {
        println("FOOTPRINT $label: footprint=${probe.footprintBytes()?.div(MB)} MB available=${probe.availableBytes()?.div(MB) ?: "n/a"} MB")
    }

    @Test
    fun theProbeReportsTheProcessFootprint() {
        val footprint = probe.footprintBytes()
        assertTrue(footprint != null && footprint > 10 * MB, "footprint $footprint")
        mark("test process")
    }

    @Test
    fun footprintAroundKokoroSupertonicAndTheSwap() {
        val kokoroDir = home?.resolve(".cache/parrot-tts-pack/kokoro")
        val supertonicDir = home?.resolve(".cache/parrot-tts-pack/supertonic")
        val g2p = home?.resolve(".cache/parrot-g2p/v1")
        if (kokoroDir == null || supertonicDir == null || g2p == null ||
            !fs.exists(kokoroDir / "model.int8.onnx") || !fs.exists(g2p / "g2p_en.bin") || !fs.exists(supertonicDir / "vocoder.int8.onnx")
        ) return println("skipped: no packs")
        mark("0 baseline")

        fun openKokoro() = KokoroOnnx(
            session = openOnnxSession((kokoroDir / "model.int8.onnx").toString(), numThreads = 4),
            voicesBin = fs.read(kokoroDir / "voices.bin") { readByteArray() },
            tokens = com.retro99.g2p.KokoroTokens(fs.read(kokoroDir / "tokens.txt") { readUtf8() }),
            loadG2p = { british -> com.retro99.g2p.KokoroG2p.load(g2p, british) },
        )

        // Each stage is its own function: its model objects (and the voices and lexicons they hold) are unreachable once it
        // returns, as in the app after release(); the locals of one long test function would keep them alive (QA-BUG-0264).
        kokoroAlone(::openKokoro)
        markAfterRelief("1e kokoro stage returned")
        supertonicAlone(supertonicDir)
        markAfterRelief("2e supertonic stage returned")
        swap(::openKokoro, supertonicDir)
        markAfterRelief("3e swap stage returned")
    }

    private fun kokoroAlone(openKokoro: () -> KokoroOnnx) {
        val kokoro = openKokoro()
        mark("1a kokoro opened")
        kokoro.generate("a", KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false)
        mark("1b kokoro warmed up")
        sentences.forEach { kokoro.generate(it, KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false) }
        mark("1c kokoro after 3 sentences")
        kokoro.close()
        mark("1d kokoro closed")
    }

    private fun supertonicAlone(supertonicDir: okio.Path) {
        val supertonic = openSupertonicOnnx(supertonicDir)
        mark("2a supertonic opened")
        supertonic.generate("a", 0, 1f, steps = 8)
        mark("2b supertonic warmed up")
        sentences.forEach { supertonic.generate(it, 0, 1f, steps = 8) }
        mark("2c supertonic after 3 sentences")
        supertonic.close()
        mark("2d supertonic closed")
    }

    /** One at a time (what the router does) against both resident (what it prevents). */
    private fun swap(openKokoro: () -> KokoroOnnx, supertonicDir: okio.Path) {
        val first = openKokoro()
        first.generate("a", KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false)
        mark("3a swap: kokoro resident")
        first.close()
        val second = openSupertonicOnnx(supertonicDir)
        second.generate("a", 0, 1f, steps = 8)
        mark("3b swap: kokoro closed, supertonic resident")
        val both = openKokoro()
        both.generate("a", KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false)
        mark("3c both resident (not allowed in the app)")
        both.close()
        second.close()
        mark("3d all closed")
    }

    private companion object {
        const val MB = 1024L * 1024
    }
}
