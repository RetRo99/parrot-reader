package com.retro99.reader.ui.tts

import com.retro99.g2p.PiperPhonemeIds
import com.retro99.g2p.SlovenianG2p
import com.retro99.g2p.spellOutSlovenianNumbers

/**
 * Piper's `sl_SI-artur-medium` (VITS) on a bare [OnnxSession]: text -> numbers spelled out -> our Slovenian rules
 * ([SlovenianG2p]) -> Piper phoneme ids ([PiperPhonemeIds], the voice json's `phoneme_id_map`) -> the model. The model
 * takes `input` (int64 [1,N]), `input_lengths` (int64 [1]) and `scales` (float [noise, length, noise_w]) in that order and
 * gives 22,050 Hz float audio. A sentence at a time, so the first sound comes after one short run.
 *
 * Not thread safe: the synthesizer runs one generation at a time.
 */
class PiperOnnx(
    private val session: OnnxSession,
    voiceJson: String,
    private val g2p: SlovenianG2p = SlovenianG2p(),
) : AutoCloseable {

    private val ids = PiperPhonemeIds.fromVoiceJson(voiceJson)
    val sampleRate: Int = number(voiceJson, "sample_rate")?.toInt() ?: DEFAULT_SAMPLE_RATE
    private val noiseScale = number(voiceJson, "noise_scale") ?: DEFAULT_NOISE
    private val lengthScale = number(voiceJson, "length_scale") ?: 1f
    private val noiseW = number(voiceJson, "noise_w") ?: DEFAULT_NOISE_W

    /**
     * Audio for [text] at [speed] (1 = the voice's own pace), or null when [isCancelled] turned true between pieces. A short
     * silence when the text has nothing to say.
     */
    fun generate(text: String, speed: Float, isCancelled: () -> Boolean = { false }): FloatArray? {
        if (!hasSomethingToSay(text)) return nothingToSaySilence(sampleRate)
        val pieces = mutableListOf<FloatArray>()
        for (phonemes in phonemePieces(g2p.phonemize(spellOutSlovenianNumbers(text)))) {
            if (isCancelled()) return null
            pieces += playableRun { if (isCancelled()) null else run(ids.ids(phonemes), speed) } ?: return null
        }
        val joined = FloatArray(pieces.sumOf { it.size })
        var at = 0
        for (piece in pieces) {
            piece.copyInto(joined, at)
            at += piece.size
        }
        return scaleSilence(joined, sampleRate).takeIf { it.isNotEmpty() } ?: nothingToSaySilence(sampleRate)
    }

    internal fun run(ids: IntArray, speed: Float): FloatArray {
        val input = LongArray(ids.size) { ids[it].toLong() }
        return session.run(
            listOf(
                OnnxTensorData.Longs(input, longArrayOf(1, input.size.toLong())),
                OnnxTensorData.Longs(longArrayOf(input.size.toLong()), longArrayOf(1)),
                OnnxTensorData.Floats(floatArrayOf(noiseScale, lengthScale / speed, noiseW), longArrayOf(3)),
            ),
        ).data
    }

    fun terminate() = session.terminate()

    override fun close() = session.close()

    companion object {
        const val DEFAULT_SAMPLE_RATE = 22_050
        private const val DEFAULT_NOISE = 0.667f
        private const val DEFAULT_NOISE_W = 0.8f

        /** The first number after `"key":` in the voice json (it has each of ours once, in `audio` and `inference`). */
        private fun number(json: String, key: String): Float? =
            Regex("\"$key\"\\s*:\\s*(-?[0-9.]+)").find(json)?.groupValues?.get(1)?.toFloatOrNull()
    }
}

/** A piece longer than this many phonemes is cut at a space: the model's memory grows with the sentence. */
internal const val PIPER_MAX_PHONEMES = 300

/**
 * [phonemes] cut into the pieces the model runs one by one: at every sentence end (`.` `!` `?`), and a sentence longer
 * than [limit] again after its last space (or comma) before the limit.
 */
internal fun phonemePieces(phonemes: String, limit: Int = PIPER_MAX_PHONEMES): List<String> {
    val pieces = mutableListOf<String>()
    for (sentence in splitAfterSentenceEnds(phonemes)) {
        var rest = sentence.trim()
        while (rest.length > limit) {
            val cut = rest.lastIndexOf(' ', limit).takeIf { it > 0 } ?: limit
            pieces += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.any { it.isLetter() }) pieces += rest
    }
    return pieces
}

private fun splitAfterSentenceEnds(text: String): List<String> {
    val out = mutableListOf<String>()
    var start = 0
    for (i in text.indices) {
        if (text[i] in ".!?" && (i + 1 == text.length || text[i + 1] == ' ')) {
            out += text.substring(start, i + 1)
            start = i + 1
        }
    }
    if (start < text.length) out += text.substring(start)
    return out
}
