package com.retro99.base.ownvoice

import kotlin.math.sqrt

const val OWN_VOICE_SAMPLE_RATE = 16_000

/** The model wants about 7 s: the consent sentence takes 6 to 9 s to read. */
const val OWN_VOICE_MIN_SECONDS = 4.0
const val OWN_VOICE_MAX_SECONDS = 15.0

/** A 50 ms window counts as speech above this RMS (about -40 dBFS); under 40 percent of windows is not a usable sample. */
private const val SPEECH_RMS = 330.0
private const val MIN_SPEECH_FRACTION = 0.4
private const val CLIP_LEVEL = 32_000
private const val MAX_CLIPPED_FRACTION = 0.01

sealed interface OwnVoiceSampleCheck {
    data object Ok : OwnVoiceSampleCheck
    data object TooShort : OwnVoiceSampleCheck
    data object TooLong : OwnVoiceSampleCheck
    data object Silent : OwnVoiceSampleCheck
    data object Clipped : OwnVoiceSampleCheck
}

fun checkOwnVoiceSample(pcm: ShortArray, sampleRate: Int = OWN_VOICE_SAMPLE_RATE): OwnVoiceSampleCheck {
    val seconds = pcm.size.toDouble() / sampleRate
    if (seconds < OWN_VOICE_MIN_SECONDS) return OwnVoiceSampleCheck.TooShort
    if (seconds > OWN_VOICE_MAX_SECONDS) return OwnVoiceSampleCheck.TooLong
    val window = sampleRate / 20
    var windows = 0
    var speech = 0
    var start = 0
    while (start + window <= pcm.size) {
        var sum = 0.0
        for (i in start until start + window) sum += pcm[i].toDouble() * pcm[i]
        if (sqrt(sum / window) > SPEECH_RMS) speech++
        windows++
        start += window
    }
    if (speech < windows * MIN_SPEECH_FRACTION) return OwnVoiceSampleCheck.Silent
    val clipped = pcm.count { sample -> sample >= CLIP_LEVEL || sample <= -CLIP_LEVEL }
    return if (clipped > pcm.size * MAX_CLIPPED_FRACTION) OwnVoiceSampleCheck.Clipped else OwnVoiceSampleCheck.Ok
}

fun pcm16ToWav(pcm: ShortArray, sampleRate: Int = OWN_VOICE_SAMPLE_RATE): ByteArray {
    val dataSize = pcm.size * 2
    val out = ByteArray(44 + dataSize)
    fun put32(at: Int, value: Int) { for (b in 0..3) out[at + b] = (value shr (8 * b)).toByte() }
    fun put16(at: Int, value: Int) { out[at] = value.toByte(); out[at + 1] = (value shr 8).toByte() }
    "RIFF".encodeToByteArray().copyInto(out, 0)
    put32(4, 36 + dataSize)
    "WAVEfmt ".encodeToByteArray().copyInto(out, 8)
    put32(16, 16); put16(20, 1); put16(22, 1); put32(24, sampleRate); put32(28, sampleRate * 2); put16(32, 2); put16(34, 16)
    "data".encodeToByteArray().copyInto(out, 36)
    put32(40, dataSize)
    pcm.forEachIndexed { i, s -> put16(44 + i * 2, s.toInt()) }
    return out
}

/** The samples and rate of a mono 16-bit PCM WAV. */
class OwnVoiceWav(val pcm: ShortArray, val sampleRate: Int)

/** Reads the 44-byte-header WAV [pcm16ToWav] and Android's recorder produce; null for anything else, including a cut-off file. */
fun wavToPcm16(bytes: ByteArray): OwnVoiceWav? {
    if (bytes.size < 44) return null
    fun u16(at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
    fun u32(at: Int) = u16(at) or (u16(at + 2) shl 16)
    if (bytes.decodeToString(0, 4) != "RIFF" || bytes.decodeToString(8, 12) != "WAVE" || bytes.decodeToString(12, 16) != "fmt ") return null
    if (u16(20) != 1 || u16(22) != 1 || u16(34) != 16 || bytes.decodeToString(36, 40) != "data") return null
    val size = u32(40)
    if (size < 0 || size % 2 != 0 || 44L + size > bytes.size) return null
    return OwnVoiceWav(ShortArray(size / 2) { i -> u16(44 + i * 2).toShort() }, u32(24))
}
