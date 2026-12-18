package com.retro99.reader.ui.m4b

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** One prepared sentence file and the encoder priming playback skips at its start (null: keep it all). */
data class M4bSentenceFile(val path: String, val primingUs: Long?)

/** One chapter: its title and its sentence files in reading order. */
data class M4bChapterFiles(val title: String?, val sentences: List<M4bSentenceFile>)

/**
 * Copies the AAC samples of every prepared sentence into one MP4 audio track, without decoding or encoding
 * again. Time is counted in whole AAC frames (1024 samples), so the chapters' starts are exact. The priming
 * frames of each sentence are dropped, as playback skips them.
 * shortcut: a priming that is not a whole number of frames drops the whole frames below it; the rest stays
 * (under 21 ms at 48 kHz).
 */
class AndroidM4bMuxer {
    /** Returns the chapters' audio (length) in order, or throws; [onProgress] gets the chapters done so far. */
    fun mux(output: File, chapters: List<M4bChapterFiles>, onProgress: (Int) -> Unit = {}): List<M4bChapterAudio> {
        output.delete()
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var rate = 0
        var frame = 0L
        val buffer = ByteBuffer.allocate(64 * 1024)
        val info = android.media.MediaCodec.BufferInfo()
        val result = mutableListOf<M4bChapterAudio>()
        try {
            for ((index, chapter) in chapters.withIndex()) {
                val startFrame = frame
                for (sentence in chapter.sentences) {
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(sentence.path)
                        check(extractor.trackCount == 1) { "Unexpected tracks in ${sentence.path}" }
                        val format = extractor.getTrackFormat(0)
                        extractor.selectTrack(0)
                        if (track < 0) {
                            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            track = muxer.addTrack(format)
                            muxer.start()
                        }
                        check(format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate) { "Mixed sample rates" }
                        var skip = (sentence.primingUs ?: 0L) * rate / 1_000_000L / AAC_FRAME
                        while (true) {
                            buffer.clear()
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) break
                            if (skip > 0) {
                                skip--
                            } else {
                                info.set(0, size, frame * AAC_FRAME * 1_000_000L / rate, 0)
                                muxer.writeSampleData(track, buffer, info)
                                frame++
                            }
                            extractor.advance()
                        }
                    } finally {
                        extractor.release()
                    }
                }
                result += M4bChapterAudio(chapter.title, (frame - startFrame) * AAC_FRAME * 1_000L / maxOf(rate, 1))
                onProgress(index + 1)
            }
            check(track >= 0) { "No audio" }
            muxer.stop()
        } catch (error: Throwable) {
            runCatching { muxer.stop() }
            output.delete()
            throw error
        } finally {
            runCatching { muxer.release() }
        }
        return result
    }

    private companion object {
        const val AAC_FRAME = 1024L
    }
}
