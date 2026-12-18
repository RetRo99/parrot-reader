package com.retro99.reader.ui.align

import com.retro99.reader.ui.tts.openOnnxSession
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Eight seconds of LibriVox's reading of The Story of Pocahontas (public domain), against what
 * the Python reference (phase-a/asr.py: numpy features, onnxruntime, greedy CTC) made of it.
 * The model test needs the model in ~/.cache/parrot-align-model (model.int8.onnx, tokens.txt, as
 * the app downloads them) and is skipped without it.
 */
class AsrGoldenTest {

    private val model = File(System.getProperty("user.home"), ".cache/parrot-align-model")

    private fun resource(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("align/$name")!!.use { it.readBytes().decodeToString() }

    private fun clip(): FloatArray {
        val bytes = javaClass.classLoader!!.getResourceAsStream("align/pocahontas-clip.wav")!!.use { it.readBytes() }
        val at = bytes.decodeToString(0, 400, throwOnInvalidSequence = false).indexOf("data")
        val start = at + 8
        val pcm = ByteBuffer.wrap(bytes, start, bytes.size - start).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray((bytes.size - start) / 2) { pcm.short / 32768f }
    }

    @Test
    fun `mel features of the clip match the Python reference frame by frame`() {
        val frames = AsrFeatures.melFrames(clip())
        val lines = resource("pocahontas-clip.feats.txt").lines().filter { it.isNotBlank() }
        val shape = lines.last().split(' ')
        assertEquals(shape[1].toInt(), frames[0].size)
        assertEquals(shape[2].toInt(), frames.size)
        for (line in lines.dropLast(1)) {
            val parts = line.split(' ')
            val frame = parts[0].toInt()
            for (mel in 0 until AsrFeatures.MELS) {
                val expected = parts[mel + 1].toFloat()
                assertTrue(abs(frames[mel][frame] - expected) < 2e-3f, "frame $frame mel $mel: ${frames[mel][frame]} against $expected")
            }
        }
    }

    @Test
    fun `the clip is heard as the Python reference heard it, token for token, within one frame`() {
        assumeTrue(File(model, "model.int8.onnx").isFile && File(model, "tokens.txt").isFile)
        val expected = resource("pocahontas-clip.tokens.tsv").lines().filter { it.isNotBlank() }.map {
            val (seconds, text) = it.split('\t')
            (seconds.toDouble() * 1000).toLong() to text
        }
        val tokens = parseTokens(File(model, "tokens.txt").readText())
        val heard = openOnnxSession(File(model, "model.int8.onnx").path, numThreads = 2).use { session ->
            NemoCtcRecognizer(session, tokens).recognize(clip())
        }
        assertEquals(expected.map { it.second }, heard.map { it.text })
        // The reference lists each token's frame by its left edge; with STAMP_FRAME_CENTRE the app's stamp is half a frame later.
        heard.zip(expected).forEach { (token, reference) ->
            val frameStart = token.startMs - if (STAMP_FRAME_CENTRE) CTC_FRAME_MS / 2 else 0
            assertTrue(abs(frameStart - reference.first) <= 40, "${token.text} in the frame at $frameStart ms against ${reference.first} ms")
        }
    }
}
