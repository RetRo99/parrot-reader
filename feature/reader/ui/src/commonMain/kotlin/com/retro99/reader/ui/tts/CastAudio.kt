package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.cast.CastVoicePool
import com.retro99.reader.domain.cast.SpokenPiece
import okio.FileSystem
import okio.Path
import kotlin.random.Random

/** Joins the sentence's pieces, each made in its own voice, into one file: one highlight, several voices. */
internal object WavJoiner {
    class Pcm(val rate: Int, val samples: FloatArray)

    /** 16-bit mono PCM only; null for anything else (the caller then reads the whole sentence in one voice). */
    fun parse(bytes: ByteArray): Pcm? {
        if (bytes.size < 44 || bytes.decodeToString(0, 0 + 4) != "RIFF" || bytes.decodeToString(8, 8 + 4) != "WAVE") return null
        fun int(p: Int) = (bytes[p].toInt() and 0xff) or ((bytes[p + 1].toInt() and 0xff) shl 8) or ((bytes[p + 2].toInt() and 0xff) shl 16) or ((bytes[p + 3].toInt() and 0xff) shl 24)
        fun short(p: Int) = (bytes[p].toInt() and 0xff) or ((bytes[p + 1].toInt() and 0xff) shl 8)
        var p = 12
        var rate = 0
        while (p + 8 <= bytes.size) {
            val id = bytes.decodeToString(p, p + 4)
            val size = int(p + 4)
            if (size < 0) return null
            if (id == "fmt " && p + 24 <= bytes.size) {
                if (short(p + 8) != 1 || short(p + 10) != 1 || short(p + 22) != 16) return null
                rate = int(p + 12)
            } else if (id == "data") {
                if (rate <= 0) return null
                val n = minOf(size, bytes.size - p - 8) / 2
                return Pcm(rate, FloatArray(n) { i -> short(p + 8 + 2 * i).toShort() / 32768f })
            }
            p += 8 + size + (size and 1)
        }
        return null
    }

    /** The parts one after the other at the first part's rate (linear resampling), [gapMs] of silence where the voice changes. */
    fun join(parts: List<Pcm>, voices: List<String>, gapMs: Int): Pcm? {
        if (parts.isEmpty()) return null
        val rate = parts.first().rate
        val out = ArrayList<FloatArray>()
        for ((i, part) in parts.withIndex()) {
            if (i > 0 && voices[i] != voices[i - 1]) out += FloatArray(rate * gapMs / 1000)
            out += if (part.rate == rate) part.samples else resample(part, rate)
        }
        val all = FloatArray(out.sumOf { it.size })
        var at = 0
        for (o in out) { o.copyInto(all, at); at += o.size }
        return Pcm(rate, all)
    }

    private fun resample(part: Pcm, rate: Int): FloatArray {
        val n = (part.samples.size.toLong() * rate / part.rate).toInt()
        return FloatArray(n) { i ->
            val pos = i.toDouble() * part.rate / rate
            val a = pos.toInt().coerceAtMost(part.samples.lastIndex)
            val b = (a + 1).coerceAtMost(part.samples.lastIndex)
            (part.samples[a] + (part.samples[b] - part.samples[a]) * (pos - a)).toFloat()
        }
    }

    /** Reads [files], joins them, writes [target]; the length in ms, or null when any file is not a 16-bit mono WAV. */
    fun joinFiles(files: List<Path>, voices: List<String>, target: Path, gapMs: Int, fs: FileSystem = systemFileSystem): Long? {
        val parts = files.map { f -> parse(fs.read(f) { readByteArray() }) ?: return null }
        val joined = join(parts, voices, gapMs) ?: return null
        // Written beside the target and moved in: a file being played is never rewritten in place.
        val temporary = target.parent!! / "${target.name}.${Random.nextLong().toULong().toString(16)}.tmp"
        try {
            writePcm16Wav(temporary, joined.samples, joined.rate, fs)
            fs.atomicMove(temporary, target)
        } finally {
            fs.delete(temporary, mustExist = false)
        }
        return joined.samples.size * 1000L / joined.rate
    }
}

/**
 * The file name of one joined cast sentence: the pieces (voice and text, with their boundaries), and the rate and pitch they
 * were made at, hashed to 64 bits (FNV-1a), so another setting is another file and a file in use is never the one rewritten.
 */
internal fun castJoinedFileName(pieces: List<SpokenPiece>, rate: Float, pitch: Float): String {
    val key = pieces.joinToString("\u0001") { it.voiceId + "\u0000" + it.text } + "\u0002${rate.toRawBits()}\u0002${pitch.toRawBits()}"
    var hash = -0x340d631b7bdddcdbL // FNV offset basis
    for (byte in key.encodeToByteArray()) hash = (hash xor (byte.toLong() and 0xff)) * 0x100000001b3L
    return "cast-${hash.toULong().toString(16).padStart(16, '0')}.wav"
}

/** The voices cast can draw on when the narrator reads in [narratorVoiceId]: the narrator's own engine, never the narrator's voice. */
internal object CastVoicePools {
    fun forNarrator(narratorVoiceId: String?, voices: List<TtsVoice>): CastVoicePool? {
        val narrator = voices.firstOrNull { it.id == narratorVoiceId } ?: return null
        val same = voices.filter { v ->
            v.id != narrator.id && !v.needsDownload &&
                if (narrator.isNeural) v.id.neuralVoicePackage() == narrator.id.neuralVoicePackage()
                else !v.isNeural && v.locale.substringBefore('-').equals(narrator.locale.substringBefore('-'), ignoreCase = true)
        }
        if (same.isEmpty()) return null
        fun male(v: TtsVoice) = v.name.contains("male", true) && !v.name.contains("female", true)
        fun female(v: TtsVoice) = v.name.contains("female", true)
        // Kokoro names say their gender; other voices do not: both genders then draw on the whole list.
        val f = same.filter(::female).ifEmpty { same }.map { it.id }
        val m = same.filter(::male).ifEmpty { same }.map { it.id }
        // The generic dialogue voice is not the narrator's: a quote nobody is known to speak still sounds spoken by someone.
        return CastVoicePool(f, m, generic = (same.filter(::female).ifEmpty { same }).last().id)
    }
}
