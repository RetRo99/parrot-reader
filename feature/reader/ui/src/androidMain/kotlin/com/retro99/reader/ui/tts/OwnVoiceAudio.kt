package com.retro99.reader.ui.tts

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioAttributes
import android.media.AudioTrack
import android.media.MediaRecorder
import com.retro99.base.ownvoice.OWN_VOICE_SAMPLE_RATE
import com.retro99.base.ownvoice.wavToPcm16
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.sqrt

/** Where a recording comes from: the microphone, or (debug builds only) a test clip standing in for it. */
interface OwnVoiceMicrophone {
    /** Records at [OWN_VOICE_SAMPLE_RATE] until [stop] completes or [maxMs] passes; [onFrame] gets the level (0..1) and elapsed ms. */
    suspend fun record(stop: CompletableDeferred<Unit>, maxMs: Long, onFrame: (level: Float, elapsedMs: Long) -> Unit): ShortArray
}

internal class AudioRecordMicrophone : OwnVoiceMicrophone {
    override suspend fun record(stop: CompletableDeferred<Unit>, maxMs: Long, onFrame: (Float, Long) -> Unit): ShortArray = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(OWN_VOICE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) throw IOException("This phone cannot record at 16 kHz")
        @Suppress("MissingPermission") // asked by the screen before it calls
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, OWN_VOICE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, OWN_VOICE_SAMPLE_RATE),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IOException("The microphone could not be opened")
        }
        val maxSamples = (maxMs * OWN_VOICE_SAMPLE_RATE / 1000).toInt()
        val all = ShortArray(maxSamples)
        var count = 0
        try {
            recorder.startRecording()
            val chunk = ShortArray(OWN_VOICE_SAMPLE_RATE / 10)
            while (!stop.isCompleted && count < maxSamples && currentCoroutineContext().isActive) {
                val read = recorder.read(chunk, 0, minOf(chunk.size, maxSamples - count))
                if (read < 0) throw IOException("The microphone stopped (error $read)")
                chunk.copyInto(all, count, 0, read)
                count += read
                onFrame(ownVoiceLevel(chunk, read), count * 1000L / OWN_VOICE_SAMPLE_RATE)
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
        all.copyOf(count)
    }
}

fun ownVoiceLevel(chunk: ShortArray, count: Int): Float {
    if (count <= 0) return 0f
    var sum = 0.0
    for (i in 0 until count) sum += chunk[i].toDouble() * chunk[i]
    return (sqrt(sum / count) / 8000.0).toFloat().coerceIn(0f, 1f)
}

/**
 * A stand-in microphone for device checks, supplied by the DEBUG build only (androidApp/src/debug; the release source set has
 * none, so no clip-as-recording code is compiled into a release). Null when no clip is pushed.
 */
fun interface OwnVoiceTestInput {
    fun microphone(): OwnVoiceMicrophone?
}

/** Plays a mono 16-bit clip to the end or until the caller's job is cancelled. */
internal suspend fun playPcm(pcm: ShortArray, sampleRate: Int) = withContext(Dispatchers.IO) {
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(pcm.size * 2)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    try {
        track.write(pcm, 0, pcm.size)
        track.play()
        while (track.playbackHeadPosition < pcm.size) {
            currentCoroutineContext().ensureActive()
            delay(50)
        }
    } finally {
        runCatching { track.stop() }
        track.release()
    }
}
