package com.retro99.reader.ui.tts

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The splice on generated AAC frames (the host has no MediaCodec): 44.1 kHz stereo, 1024 samples a frame. */
class AacSplicerTest {

    private val frameUs = 1_024_000_000L / 44_100

    /** A file of [seconds] of frames; its frames start at 0 like a real m4a's. */
    private class Frames(val frameUs: Long, seconds: Int, override val sampleRate: Int = 44_100, override val channels: Int = 2) : AacFrameSource {
        private val count = (seconds * 1_000_000L / frameUs).toInt()
        private var index = 0
        var released = false
        override fun seekTo(us: Long) { index = (us / frameUs).toInt().coerceIn(0, count) }
        override fun sampleTimeUs() = if (index >= count) -1L else index * frameUs
        override fun read(buffer: ByteBuffer): Int = if (index >= count) -1 else 100.also { buffer.put(ByteArray(it)) }
        override fun advance() { index++ }
        override fun release() { released = true }
    }

    private class Sink : AacFrameSink {
        var frames = 0
        var lastTimeUs = -1L
        var finished = false
        var aborted = false
        override fun write(buffer: ByteBuffer, size: Int, timeUs: Long) { frames++; lastTimeUs = timeUs }
        override fun finish() = true.also { finished = true }
        override fun abort() { aborted = true }
    }

    private fun splice(segments: List<AacSegment>, sources: List<Frames>, sink: Sink, capUs: Long = 60_000_000L): Long? {
        var next = 0
        return spliceFrames(segments, open = { sources.getOrNull(next++) }, startSink = { sink }, capUs = capUs)
    }

    private fun endOf(sink: Sink) = sink.lastTimeUs + frameUs

    @Test
    fun `three 30 second sentences make a clip of at most 60 seconds`() {
        val sink = Sink()
        val length = assertNotNull(splice(List(3) { AacSegment("s$it") }, List(3) { Frames(frameUs, 30) }, sink))
        assertTrue(length <= 60_000_000L, "length $length")
        assertTrue(endOf(sink) <= 60_000_000L, "last frame ends at ${endOf(sink)}")
        assertTrue(length > 59_000_000L, "and not much shorter: $length")
        assertTrue(sink.finished)
    }

    @Test
    fun `a narrator span of 90 seconds from a long file is cut at 60 seconds`() {
        val sink = Sink()
        val span = AacSegment("chapter", fromUs = 10_000_000L, toUs = 100_000_000L)
        val length = assertNotNull(splice(listOf(span), listOf(Frames(frameUs, 600)), sink))
        assertTrue(length <= 60_000_000L, "length $length")
        assertTrue(endOf(sink) <= 60_000_000L, "last frame ends at ${endOf(sink)}")
    }

    @Test
    fun `a narrator selection across two chapter files joins both and still stops at 60 seconds`() {
        val sink = Sink()
        val parts = listOf(AacSegment("ch1", 20_000_000L, 50_000_000L), AacSegment("ch2", 0L, 50_000_000L))
        val length = assertNotNull(splice(parts, listOf(Frames(frameUs, 60), Frames(frameUs, 60)), sink))
        assertTrue(length in 59_000_000L..60_000_000L, "length $length")
        assertTrue(endOf(sink) <= 60_000_000L)
    }

    @Test
    fun `a clip shorter than the cap keeps all of it`() {
        val sink = Sink()
        val length = assertNotNull(splice(listOf(AacSegment("a")), listOf(Frames(frameUs, 5)), sink))
        assertTrue(length in 4_900_000L..5_100_000L, "length $length")
    }

    @Test
    fun `segments of another sample rate make no clip and leave nothing`() {
        val sink = Sink()
        val sources = listOf(Frames(frameUs, 5), Frames(frameUs, 5, sampleRate = 24_000))
        assertNull(splice(listOf(AacSegment("a"), AacSegment("b")), sources, sink))
        assertTrue(sources.all { it.released })
    }

    @Test
    fun `no segments and an unreadable file make no clip`() {
        assertNull(splice(emptyList(), emptyList(), Sink()))
        val sink = Sink()
        assertNull(splice(listOf(AacSegment("missing")), emptyList(), sink))
    }
}
