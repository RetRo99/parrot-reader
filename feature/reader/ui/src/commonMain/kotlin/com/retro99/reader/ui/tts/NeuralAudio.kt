package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.Buffer
import okio.FileSystem
import okio.Path
import kotlin.math.abs

/** Writes mono float samples as a 16-bit PCM WAV, as sherpa-onnx's `GeneratedAudio.save` did. */
internal fun writePcm16Wav(file: Path, samples: FloatArray, sampleRate: Int, fs: FileSystem = systemFileSystem) {
    val wav = pcm16Wav(samples, sampleRate)
    fs.write(file) { writeAll(wav) }
}

internal fun pcm16Wav(samples: FloatArray, sampleRate: Int): Buffer {
    val wav = pcm16WavHeader(sampleRate, samples.size * 2L)
    val samplesPerChunk = 4096
    val bytes = ByteArray(minOf(samples.size, samplesPerChunk) * 2)
    for (start in samples.indices step samplesPerChunk) {
        val count = minOf(samples.size - start, samplesPerChunk)
        for (i in 0 until count) {
            val pcm = (samples[start + i] * 32767f).toInt().coerceIn(-32768, 32767)
            bytes[i * 2] = pcm.toByte()
            bytes[i * 2 + 1] = (pcm shr 8).toByte()
        }
        wav.write(bytes, 0, count * 2)
    }
    return wav
}

internal fun joinPcm(parts: List<FloatArray>, gapSamples: Int = 0): FloatArray {
    parts.singleOrNull()?.let { return it }
    val gapCount = (parts.size - 1).coerceAtLeast(0)
    val audio = FloatArray(parts.sumOf { it.size } + gapCount * gapSamples)
    var offset = 0
    for (part in parts) {
        part.copyInto(audio, offset)
        offset += part.size + gapSamples
    }
    return audio
}

internal fun pcm16WavHeader(sampleRate: Int, dataBytes: Long): Buffer = Buffer()
    .writeUtf8("RIFF").writeIntLe((36 + dataBytes).toInt()).writeUtf8("WAVE")
    .writeUtf8("fmt ").writeIntLe(16).writeShortLe(1).writeShortLe(1)
    .writeIntLe(sampleRate).writeIntLe(sampleRate * 2).writeShortLe(2).writeShortLe(16)
    .writeUtf8("data").writeIntLe(dataBytes.toInt())

/** False for a model's audio that would play as nothing: any NaN (the WAV writes it as 0), or all below one 16-bit step. */
internal fun isPlayableAudio(samples: FloatArray): Boolean =
    samples.none { it.isNaN() } && samples.any { abs(it) >= 1f / 32767f }

/** A rerun can help a model with random ops; three runs are the limit, so a live sentence soon fails its usual way. */
internal const val MODEL_RUNS_PER_PIECE = 3

/**
 * [model]'s audio for one piece, or null when it was cancelled. Throws when no run gave
 * [isPlayableAudio] audio, so silence is never saved as a sentence. An empty piece has no audio to
 * judge: the caller turns that into nothing-to-say silence.
 */
internal inline fun playableRun(model: () -> FloatArray?): FloatArray? {
    repeat(MODEL_RUNS_PER_PIECE) {
        val audio = model() ?: return null
        if (audio.isEmpty() || isPlayableAudio(audio)) return audio
    }
    error("The model gave NaN or silence $MODEL_RUNS_PER_PIECE times")
}

/** Little-endian float32 values, the layout of Kokoro's voices.bin and Supertonic's voice.bin. */
internal fun ByteArray.littleEndianFloats(offset: Int = 0, count: Int = (size - offset) / 4): FloatArray =
    FloatArray(count) { Float.fromBits(littleEndianInt(offset + it * 4)) }

/** Little-endian int32 values (Supertonic's unicode_indexer.bin). */
internal fun ByteArray.littleEndianInts(): IntArray = IntArray(size / 4) { littleEndianInt(it * 4) }

private fun ByteArray.littleEndianInt(p: Int): Int =
    (this[p].toInt() and 0xFF) or ((this[p + 1].toInt() and 0xFF) shl 8) or
        ((this[p + 2].toInt() and 0xFF) shl 16) or ((this[p + 3].toInt() and 0xFF) shl 24)

internal fun ByteArray.littleEndianLong(offset: Int): Long {
    var value = 0L
    for (i in 7 downTo 0) value = (value shl 8) or (this[offset + i].toLong() and 0xFF)
    return value
}

/**
 * Shortens every pause longer than 0.2 s to [scale] of its length. A port of sherpa-onnx's
 * `GeneratedAudio::ScaleSilence` (Apache-2.0), which ran on every Kokoro sentence with
 * sherpa's default scale of 0.2, so the new path keeps the same pacing.
 */
internal fun scaleSilence(samples: FloatArray, sampleRate: Int, scale: Float = 0.2f): FloatArray {
    if (scale == 1f) return samples
    val threshold = (sampleRate * 0.2f).toInt()
    val intervals = mutableListOf<IntRange>()
    var last = -1
    for (i in samples.indices) {
        if (abs(samples[i]) <= 0.01f) {
            if (last == -1) last = i
            continue
        }
        if (last != -1 && i - last >= threshold) intervals += last until i
        last = -1
    }
    if (last != -1 && samples.size - last > threshold) intervals += last until samples.size
    if (intervals.isEmpty()) return samples

    val removed = intervals.sumOf { interval ->
        val length = interval.last - interval.first + 1
        length - (length * scale).toInt()
    }
    val out = FloatArray(samples.size - removed)
    var n = 0
    var i = 0
    for (interval in intervals) {
        samples.copyInto(out, n, i, interval.first).also { n += interval.first - i }
        val keep = ((interval.last + 1 - interval.first) * scale).toInt()
        samples.copyInto(out, n, interval.first, interval.first + keep).also { n += keep }
        i = interval.last + 1
    }
    samples.copyInto(out, n, i, samples.size)
    return out
}

/** How long a sentence with nothing to say (">", only punctuation or an emoji) stays silent. */
internal const val NOTHING_TO_SAY_SILENCE_SECONDS = 0.25f

/**
 * Silence for a sentence the voice has nothing to say for. The sentence keeps its index and
 * gets this instead of no audio, which playback and chapter preparation took as a failure.
 */
internal fun nothingToSaySilence(sampleRate: Int) = FloatArray((NOTHING_TO_SAY_SILENCE_SECONDS * sampleRate).toInt())

/** False for text with no letter or digit: a stray ">", only punctuation, only an emoji. */
internal fun hasSomethingToSay(text: String) = text.any { it.isLetterOrDigit() }
