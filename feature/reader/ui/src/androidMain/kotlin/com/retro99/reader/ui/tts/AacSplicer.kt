package com.retro99.reader.ui.tts

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** A stretch of one AAC file (m4a, m4b, mp4 audio), in microseconds from its start. */
internal class AacSegment(val path: String, val fromUs: Long = 0L, val toUs: Long = Long.MAX_VALUE)

/** The compressed frames of one stretch of one file; the Android one wraps MediaExtractor, a test's is a list. */
internal interface AacFrameSource {
    val sampleRate: Int
    val channels: Int
    fun seekTo(us: Long)
    /** The next frame's time in microseconds, or -1 at the end. */
    fun sampleTimeUs(): Long
    /** Reads the next frame into [buffer]; its size, or -1 at the end. */
    fun read(buffer: ByteBuffer): Int
    fun advance()
    fun release()
}

internal interface AacFrameSink {
    fun write(buffer: ByteBuffer, size: Int, timeUs: Long)
    /** Closes the file; false when it could not be finished. */
    fun finish(): Boolean
    fun abort()
}

/**
 * Joins stretches of AAC files into one m4a without decoding: the compressed frames are copied,
 * so prepared sentence audio and a narrator's own recording are used as they are. Every segment
 * must have the same sample rate and channel count; the output never runs past [capUs].
 */
internal object AacSplicer {

    /** The output's length in microseconds, or null when it could not be made (nothing is left at [output]). */
    fun splice(segments: List<AacSegment>, output: File, capUs: Long): Long? {
        var sink: MuxerSink? = null
        val length = try {
            spliceFrames(
                segments,
                open = { ExtractorFrames.open(it) },
                startSink = { first -> MuxerSink(output, (first as ExtractorFrames).format).also { sink = it } },
                capUs = capUs,
            )
        } catch (error: Exception) {
            null
        }
        if (length == null) { sink?.abort(); output.delete() }
        return length
    }
}

/** The splice itself, on any frame source and sink: the length written, or null when nothing could be. */
internal fun spliceFrames(
    segments: List<AacSegment>,
    open: (AacSegment) -> AacFrameSource?,
    startSink: (AacFrameSource) -> AacFrameSink,
    capUs: Long,
): Long? {
    var sink: AacFrameSink? = null
    var rate = 0
    var channels = 0
    var offsetUs = 0L
    var written = 0
    try {
        val buffer = ByteBuffer.allocate(64 * 1024)
        for (segment in segments) {
            val frames = open(segment) ?: return null
            try {
                if (sink == null) {
                    rate = frames.sampleRate
                    channels = frames.channels
                    sink = startSink(frames)
                } else if (frames.sampleRate != rate || frames.channels != channels) return null
                frames.seekTo(segment.fromUs)
                val frameUs = 1_024_000_000L / rate
                var lastEndUs = offsetUs
                var capped = false
                while (true) {
                    val time = frames.sampleTimeUs()
                    if (time < 0 || time > segment.toUs) break
                    if (time < segment.fromUs) { frames.advance(); continue }
                    val at = offsetUs + (time - segment.fromUs)
                    // A frame that would end after the cap is not written: the clip is never longer than 60 seconds.
                    if (at + frameUs > capUs) { capped = true; break }
                    buffer.clear()
                    val size = frames.read(buffer)
                    if (size < 0) break
                    sink.write(buffer, size, at)
                    written++
                    lastEndUs = at + frameUs
                    frames.advance()
                }
                offsetUs = lastEndUs
                if (capped) break
            } finally {
                frames.release()
            }
            if (offsetUs >= capUs) break
        }
        if (written == 0) return null
        return if (sink!!.finish()) offsetUs else null
    } catch (error: Exception) {
        return null
    } finally {
        if (written == 0) sink?.abort()
    }
}

private class ExtractorFrames(private val extractor: MediaExtractor, val format: MediaFormat) : AacFrameSource {
    override val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    override val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    override fun seekTo(us: Long) = extractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    override fun sampleTimeUs() = extractor.sampleTime
    override fun read(buffer: ByteBuffer) = extractor.readSampleData(buffer, 0)
    override fun advance() { extractor.advance() }
    override fun release() = extractor.release()

    companion object {
        fun open(segment: AacSegment): ExtractorFrames? {
            val extractor = MediaExtractor()
            return try {
                extractor.setDataSource(segment.path)
                val index = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return null.also { extractor.release() }
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC) return null.also { extractor.release() }
                extractor.selectTrack(index)
                ExtractorFrames(extractor, format)
            } catch (error: Exception) {
                extractor.release()
                null
            }
        }
    }
}

private class MuxerSink(output: File, format: MediaFormat) : AacFrameSink {
    private val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val track = muxer.addTrack(format)
    private val info = MediaCodec.BufferInfo()
    private var started = false

    init { muxer.start(); started = true }

    override fun write(buffer: ByteBuffer, size: Int, timeUs: Long) {
        info.set(0, size, timeUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
        muxer.writeSampleData(track, buffer, info)
    }

    override fun finish(): Boolean = try { muxer.stop(); started = false; muxer.release(); true } catch (error: Exception) { false }

    override fun abort() {
        runCatching { if (started) muxer.stop() }
        runCatching { muxer.release() }
        started = false
    }
}
