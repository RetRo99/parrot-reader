package com.retro99.parrot.android.qa

import com.retro99.base.ownvoice.OWN_VOICE_SAMPLE_RATE
import com.retro99.base.ownvoice.wavToPcm16
import com.retro99.reader.ui.tts.OwnVoiceMicrophone
import com.retro99.reader.ui.tts.ownVoiceLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** DEBUG BUILDS ONLY (this file is in androidApp/src/debug): plays `files/ownvoice/test-input.wav` as if it was spoken, for the device check. */
class OwnVoiceFileMicrophone(private val file: File) : OwnVoiceMicrophone {
    override suspend fun record(stop: CompletableDeferred<Unit>, maxMs: Long, onFrame: (Float, Long) -> Unit): ShortArray = withContext(Dispatchers.IO) {
        val wav = wavToPcm16(file.readBytes()) ?: throw IOException("test-input.wav is not a mono 16-bit WAV")
        val pcm = if (wav.sampleRate == OWN_VOICE_SAMPLE_RATE) wav.pcm else resample(wav.pcm, wav.sampleRate)
        val limit = minOf(pcm.size, (maxMs * OWN_VOICE_SAMPLE_RATE / 1000).toInt())
        var at = 0
        while (!stop.isCompleted && at < limit) {
            onFrame(ownVoiceLevel(pcm.copyOfRange(at, minOf(at + 1600, limit)), minOf(1600, limit - at)), at * 1000L / OWN_VOICE_SAMPLE_RATE)
            at += 1600
            delay(100)
        }
        pcm.copyOf(limit)
    }

    private fun resample(pcm: ShortArray, from: Int): ShortArray = ShortArray((pcm.size.toLong() * OWN_VOICE_SAMPLE_RATE / from).toInt()) { i ->
        pcm[(i.toLong() * from / OWN_VOICE_SAMPLE_RATE).toInt().coerceAtMost(pcm.lastIndex)]
    }
}
