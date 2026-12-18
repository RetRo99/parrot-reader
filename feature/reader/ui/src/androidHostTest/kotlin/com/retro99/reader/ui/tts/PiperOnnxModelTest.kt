package com.retro99.reader.ui.tts

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The real artur model on the desktop onnxruntime, when `PARROT_PIPER_ARTUR_DIR` names a folder holding
 * `sl_SI-artur-medium.onnx` and its `.json` (the pack's two files); does nothing without it. It proves the input names, the
 * order, the scales and the 22,050 Hz audio end to end, and prints the real-time factor.
 */
class PiperOnnxModelTest {
    @Test
    fun `the real model speaks a Slovenian sentence`() {
        val dir = System.getenv("PARROT_PIPER_ARTUR_DIR")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val session = openOnnxSession(File(dir, "sl_SI-artur-medium.onnx").path, numThreads = 4)
        PiperOnnx(session, File(dir, "sl_SI-artur-medium.onnx.json").readText()).use { piper ->
            val text = "Jaz grem na gornjo stran. V šoli imamo 25 učencev, ki se učijo slovenščino."
            piper.generate("Dober dan.", 1f) // warm-up
            val started = System.nanoTime()
            val audio = checkNotNull(piper.generate(text, 1f))
            val seconds = (System.nanoTime() - started) / 1e9
            val audioSeconds = audio.size.toDouble() / piper.sampleRate
            println("PIPER_REAL audio=%.2fs run=%.2fs rtf=%.3f".format(audioSeconds, seconds, seconds / audioSeconds))
            assertTrue(isPlayableAudio(audio))
            assertTrue(audioSeconds in 4.0..14.0, "audio $audioSeconds s")
        }
    }
}
