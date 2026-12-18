package com.retro99.reader.ui.align

import com.retro99.reader.ui.tts.OnnxSession
import com.retro99.reader.ui.tts.OnnxTensorData
import kotlin.math.roundToLong

/** One BPE token the speech model heard, [startMs] after the start of the audio it was given. */
internal class AsrToken(val startMs: Long, val text: String)

/** Speech to tokens for one window (up to 30 s) of 16 kHz mono audio. */
internal fun interface WindowRecognizer {
    fun recognize(samples: FloatArray): List<AsrToken>
}

/** The encoder emits one frame per 40 ms of audio. */
internal const val CTC_FRAME_MS = 40L

/**
 * Whether a token is stamped at the centre of its model frame and not at its left edge. Off: the centre is 20 ms nearer the
 * forced-alignment reference (within 0.1 s of it 88 % -> 91 %), but against the first loud frame after a pause it doubles the
 * starts that come late (more than 50 ms after it: 5.8 % -> 10.1 % of 1830 sentences, 2026-11-14, align-accuracy-port NOTES),
 * and a highlight that comes late is worse than one a little early.
 */
internal const val STAMP_FRAME_CENTRE = false

/**
 * Greedy CTC: the best token of each frame, repeats collapsed, blanks (the last id) dropped.
 * [logProbs] is [frames][vocabulary], flat. A token is stamped at its frame's left edge, or at its centre with [centre].
 */
internal fun greedyCtc(logProbs: FloatArray, frames: Int, vocabulary: Int, tokens: List<String>, frameMs: Long = CTC_FRAME_MS, centre: Boolean = STAMP_FRAME_CENTRE): List<AsrToken> {
    val blank = vocabulary - 1
    val out = ArrayList<AsrToken>()
    var previous = -1
    for (t in 0 until frames) {
        var best = 0
        var bestValue = Float.NEGATIVE_INFINITY
        val base = t * vocabulary
        for (v in 0 until vocabulary) if (logProbs[base + v] > bestValue) { bestValue = logProbs[base + v]; best = v }
        if (best != previous && best != blank) out += AsrToken(t * frameMs + if (centre) frameMs / 2 else 0, tokens[best])
        previous = best
    }
    return out
}

/** The model's per-frame log-probabilities for a window: [frames] x [vocabulary], flat; one frame per [frameMs] (40 ms for a Conformer, 80 ms for a FastConformer). */
internal class CtcLogProbs(val data: FloatArray, val frames: Int, val vocabulary: Int, val frameMs: Long = CTC_FRAME_MS)

/** NeMo Conformer-CTC (sherpa-onnx's int8 packaging): `audio_signal` [1,80,T], `length` [1], log-probs out. */
internal class NemoCtcRecognizer(private val session: OnnxSession, private val tokens: List<String>) : WindowRecognizer {
    override fun recognize(samples: FloatArray): List<AsrToken> {
        val lp = logProbs(samples) ?: return emptyList()
        return greedyCtc(lp.data, lp.frames, lp.vocabulary, tokens, lp.frameMs)
    }

    fun logProbs(samples: FloatArray): CtcLogProbs? {
        val mel = AsrFeatures.melFrames(samples)
        val frames = mel[0].size
        if (frames == 0) return null
        val flat = FloatArray(AsrFeatures.MELS * frames)
        for (i in 0 until AsrFeatures.MELS) mel[i].copyInto(flat, i * frames)
        val out = session.run(
            listOf(
                OnnxTensorData.Floats(flat, longArrayOf(1, AsrFeatures.MELS.toLong(), frames.toLong())),
                OnnxTensorData.Longs(longArrayOf(frames.toLong()), longArrayOf(1)),
            ),
        )
        val vocabulary = out.shape.last().toInt()
        val outFrames = out.data.size / vocabulary
        // The encoder takes 4 (Conformer) or 8 (FastConformer) 10 ms feature frames per output frame.
        return CtcLogProbs(out.data, outFrames, vocabulary, 10L * (frames.toDouble() / outFrames).roundToLong())
    }
}

/** tokens.txt: one `token id` per line, as sherpa-onnx ships it. */
internal fun parseTokens(text: String): List<String> {
    val byId = HashMap<Int, String>()
    for (line in text.lines()) {
        val at = line.lastIndexOf(' ')
        if (at > 0) byId[line.substring(at + 1).toInt()] = line.substring(0, at)
    }
    return List(byId.size) { byId.getValue(it) }
}
