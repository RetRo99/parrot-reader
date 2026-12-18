package com.retro99.reader.ui.align

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteOrder

/**
 * One audio file (mp3, m4a, m4b, ogg: whatever MediaCodec decodes) as 16 kHz mono floats, streamed so a ten-hour
 * book is never in memory. [stream] seeks to the sync point before [fromMs] and drops the decoded samples up to it.
 */
internal class AndroidTrackAudio(private val file: File) : TrackAudio {

    override val durationMs: Long by lazy {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val format = extractor.getTrackFormat(audioTrack(extractor))
            if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
        } finally {
            extractor.release()
        }
    }

    private fun audioTrack(extractor: MediaExtractor): Int =
        (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }

    override suspend fun stream(fromMs: Long, onChunk: suspend (FloatArray) -> Unit) {
        val streamStart = System.nanoTime()
        var inChunk = 0L
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val index = audioTrack(extractor)
            val format = extractor.getTrackFormat(index)
            extractor.selectTrack(index)
            if (fromMs > 0) extractor.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var resampler = PcmResampler(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var toDrop = -1L
            suspend fun handle(out: Int) {
                when {
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val changed = codec.outputFormat
                        resampler = PcmResampler(changed.getInteger(MediaFormat.KEY_SAMPLE_RATE), changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    }
                    out >= 0 -> {
                        if (info.size > 0) {
                            if (toDrop < 0) toDrop = ((fromMs * 1000 - info.presentationTimeUs) * AsrFeatures.SAMPLE_RATE / 1_000_000).coerceAtLeast(0)
                            val buffer = codec.getOutputBuffer(out)!!.order(ByteOrder.nativeOrder())
                            buffer.position(info.offset).limit(info.offset + info.size)
                            val pcm = ShortArray(info.size / 2)
                            buffer.asShortBuffer().get(pcm)
                            val resampleStart = System.nanoTime()
                            var floats = resampler.push(pcm)
                            resampleNs += System.nanoTime() - resampleStart
                            if (toDrop > 0) {
                                val drop = minOf(toDrop, floats.size.toLong()).toInt()
                                floats = floats.copyOfRange(drop, floats.size)
                                toDrop -= drop
                            }
                            if (floats.isNotEmpty()) { val c = System.nanoTime(); onChunk(floats); inChunk += System.nanoTime() - c }
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(out, false)
                    }
                }
            }
            // Feed every free input buffer and drain every ready output before waiting: one frame at a time left the decoder idle between hand-offs.
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                var progressed = false
                while (!inputDone) {
                    val slot = codec.dequeueInputBuffer(0)
                    if (slot < 0) break
                    val size = extractor.readSampleData(codec.getInputBuffer(slot)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    progressed = true
                }
                while (!outputDone) {
                    val out = codec.dequeueOutputBuffer(info, 0)
                    if (out == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    progressed = true
                    handle(out)
                }
                if (!progressed && !outputDone) {
                    val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (out != MediaCodec.INFO_TRY_AGAIN_LATER) handle(out)
                }
            }
            val tail = resampler.finish()
            if (tail.isNotEmpty() && toDrop <= 0) { val c = System.nanoTime(); onChunk(tail); inChunk += System.nanoTime() - c }
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
            busyNs += System.nanoTime() - streamStart - inChunk
        }
    }

    companion object {
        /** Time spent resampling by all tracks so far, for the report's split of the decode stage. */
        @Volatile var resampleNs = 0L

        /** Time the decoder thread was busy (decode and resample) on all tracks so far, without the waits for the speech model. */
        @Volatile var busyNs = 0L
        private const val TIMEOUT_US = 5_000L
    }
}
