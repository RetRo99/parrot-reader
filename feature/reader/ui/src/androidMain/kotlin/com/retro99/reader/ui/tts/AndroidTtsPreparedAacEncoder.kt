package com.retro99.reader.ui.tts

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path
import org.koin.core.annotation.Single
import co.touchlab.kermit.Logger

/**
 * The production encoder. Prepared audio is AAC-LC mono at about 48 kbit/s in an `.m4a`
 * file: roughly seven times smaller than the WAV, with 87 to 127 ms of the encoder's own
 * padding per sentence, which the owner accepted. A sentence that cannot be encoded fails;
 * there is no fallback to a copied WAV, so a chapter is all one format.
 */
@Single(binds = [AndroidTtsPreparedAacEncoder::class, TtsPreparedAudioEncoder::class])
class AndroidTtsPreparedAacEncoder : TtsPreparedAudioEncoder {
    override suspend fun encode(wav: Path, output: Path): PreparedAudioEncoding = withContext(Dispatchers.IO) {
        var encoder: String? = null
        var sampleRate = 0
        val encoded = TtsPreparedAudioEncoderCore { source, pcm, staging ->
            val codec = AndroidPreparedAacCodec(staging.toFile(), pcm.sampleRate)
            encoder = codec.name
            sampleRate = pcm.sampleRate
            TtsPreparedAacPump().encode(source, pcm, codec)
        }.encode(wav, output)
        // RA-25: the codec that wrote the file, and its priming when measured, go into the chapter's manifest.
        if (encoded is PreparedAudioEncoding.Success) {
            encoded.copy(encoder = encoder, primingUs = aacPrimingUs(encoder, sampleRate))
        } else {
            encoded
        }
    }
}

/**
 * RA-25: the priming of the AAC encoders it was measured on (decoded prepared files lined up
 * with their source PCM by correlation, run F5b); null for any other, whose files then play
 * whole. createEncoderByType may pick a vendor encoder with its own priming.
 */
internal fun aacPrimingUs(encoder: String?, sampleRate: Int): Long? {
    val samples = MEASURED_AAC_PRIMING_SAMPLES[encoder] ?: return null
    if (sampleRate <= 0) return null
    return samples * 1_000_000L / sampleRate
}

@Volatile private var loggedEncoder: String? = null

private val MEASURED_AAC_PRIMING_SAMPLES = mapOf(
    "c2.android.aac.encoder" to 2_048L,
)

private class AndroidPreparedAacCodec(private val output: File, sampleRate: Int) : PreparedAacCodec {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    val name: String = codec.name.also { name ->
        // Once per encoder and process: which codec this phone picks (RA-25).
        if (loggedEncoder != name) {
            loggedEncoder = name
            runCatching { Logger.i(tag = "PreparedAac") { "encoder=$name rate=$sampleRate primingUs=${aacPrimingUs(name, sampleRate)}" } }
        }
    }
    private var muxer: MediaMuxer? = null
    private var codecStarted = false
    private var muxerStarted = false
    private var track = -1
    private var inputIndex = -1
    private var input: java.nio.ByteBuffer? = null
    private val info = MediaCodec.BufferInfo()

    init {
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            codec.start()
            codecStarted = true
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    override fun inputBuffer(): Int? {
        // A full input queue can depend on us releasing output buffers before it frees up.
        inputIndex = codec.dequeueInputBuffer(0)
        if (inputIndex < 0) return null
        val buffer = checkNotNull(codec.getInputBuffer(inputIndex))
        buffer.clear()
        input = buffer
        return buffer.remaining()
    }

    override fun queueInput(bytes: ByteArray, size: Int, presentationTimeUs: Long, endOfStream: Boolean) {
        check(inputIndex >= 0)
        if (size > 0) checkNotNull(input).put(bytes, 0, size)
        input = null
        codec.queueInputBuffer(
            inputIndex, 0, size, presentationTimeUs,
            if (endOfStream) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
        )
        inputIndex = -1
    }

    override fun drainOutput(): PreparedAacOutput {
        val index = codec.dequeueOutputBuffer(info, 10_000)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            check(!muxerStarted) { "AAC output format changed twice" }
            track = checkNotNull(muxer).addTrack(codec.outputFormat)
            checkNotNull(muxer).start()
            muxerStarted = true
            return PreparedAacOutput.PROGRESS
        }
        if (index < 0) return PreparedAacOutput.WAIT
        try {
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                check(muxerStarted) { "AAC sample arrived before output format" }
                val buffer = checkNotNull(codec.getOutputBuffer(index))
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                checkNotNull(muxer).writeSampleData(track, buffer, info)
            }
            return if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                PreparedAacOutput.END
            } else PreparedAacOutput.PROGRESS
        } finally {
            codec.releaseOutputBuffer(index, false)
        }
    }

    override fun finish(): Long {
        check(muxerStarted)
        checkNotNull(muxer).stop()
        muxerStarted = false
        // Never substitute the WAV duration: the format gate needs the actual container duration.
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(output.absolutePath)
            check(extractor.trackCount == 1)
            extractor.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION) / 1_000
        } finally {
            extractor.release()
        }
    }

    override fun close() {
        if (codecStarted) runCatching { codec.stop() }
        runCatching { codec.release() }
        if (muxerStarted) runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
        codecStarted = false
        muxerStarted = false
        muxer = null
    }
}
