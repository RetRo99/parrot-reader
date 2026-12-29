@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.tts

import kotlin.js.JsAny
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WebKokoroVoiceTest {
    @Test
    fun invalidWorkerAudioIsRetriedBeforeWritingTheWav() = runTest {
        val previous = installKokoroWorker()
        try {
            val voice = WebKokoroVoice()
            assertTrue(voice.load())

            queueWorkerAudio(invalidRuns = 1)
            assertEquals("blob:kokoro-fixture", voice.synthesize("Hello.", "kokoro:0", 1f, null))
            assertEquals(2, workerRunCount())
            assertEquals(24_000, wavSampleRate())
            assertEquals(16_383, wavPcmSample(0))
            assertEquals(-8_191, wavPcmSample(1))

            queueWorkerAudio(invalidRuns = 3)
            assertNull(voice.synthesize("Hello.", "kokoro:0", 1f, null))
            assertEquals(3, workerRunCount())
        } finally {
            closeWebNeuralModel()
            restoreKokoroWorker(previous)
        }
    }
}

private fun installKokoroWorker(): JsAny? = js(
    """(() => {
        const previous = globalThis.parrotVoices ?? null;
        const encoder = new TextEncoder();
        // The lexicon handles the test sentence. The G2P weights only need a valid file header.
        const g2p = new Uint8Array(12 + 12 * 8);
        g2p.set(encoder.encode("G2PE"));
        const weights = new DataView(g2p.buffer);
        weights.setInt32(4, 1, true);
        weights.setInt32(8, 12, true);
        for (let i = 0; i < 12; i++) weights.setInt32(12 + i * 8, 1, true);
        const files = {
            "lexicon-us-en.txt": encoder.encode("hello h\n"),
            "tokens.txt": encoder.encode("h 5\n. 4\n"),
            "voices.bin": new Uint8Array(510 * 256 * 4),
            "g2p_en.bin": g2p,
        };
        const kokoro = {
            runs: 0,
            invalidRuns: 0,
            open: async () => null,
            close: async () => null,
            run: async () => new Float32Array(++kokoro.runs <= kokoro.invalidRuns
                ? [NaN, 0.5] : [0.5, -0.25]),
            wavUrl: bytes => {
                kokoro.wav = new DataView(bytes.buffer);
                return "blob:kokoro-fixture";
            },
        };
        globalThis.parrotVoices = { read: async path => files[path] ?? new Uint8Array(0), kokoro };
        return previous;
    })()""",
)

private fun queueWorkerAudio(invalidRuns: Int): Unit = js(
    "Object.assign(globalThis.parrotVoices.kokoro, { runs: 0, invalidRuns })",
)
private fun workerRunCount(): Int = js("globalThis.parrotVoices.kokoro.runs")
private fun wavSampleRate(): Int = js("globalThis.parrotVoices.kokoro.wav.getUint32(24, true)")
private fun wavPcmSample(index: Int): Int = js("globalThis.parrotVoices.kokoro.wav.getInt16(44 + index * 2, true)")
private fun restoreKokoroWorker(previous: JsAny?): Unit = js("globalThis.parrotVoices = previous")
