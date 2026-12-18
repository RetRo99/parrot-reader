package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlin.time.TimeSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/** Platform owns codec buffers and muxing; the bounded feed/drain protocol is host tested. */
internal interface PreparedAacCodec : AutoCloseable {
    /** Takes the next free input buffer, emptied, and returns how many bytes it holds; null when none is free yet. */
    fun inputBuffer(): Int?

    /** Copies [size] bytes of [bytes] into the buffer [inputBuffer] took, and queues it. */
    fun queueInput(bytes: ByteArray, size: Int, presentationTimeUs: Long, endOfStream: Boolean)
    fun drainOutput(): PreparedAacOutput
    fun finish(): Long
}

internal enum class PreparedAacOutput { WAIT, PROGRESS, END }

internal class TtsPreparedAacPump(
    private val nanoTime: () -> Long = ::monotonicNanos,
) {
    suspend fun encode(wav: Path, pcm: PreparedPcmWav, codec: PreparedAacCodec): Long = codec.use {
        systemFileSystem.openReadOnly(wav).use { handle -> handle.source(pcm.dataOffset).buffer().use source@{ input ->
            var sent = 0L
            var inputEnded = false
            var lastProgress = nanoTime()
            val bytes = ByteArray(16_384)
            while (true) {
                currentCoroutineContext().ensureActive()
                var progressed = false
                if (!inputEnded) {
                    codec.inputBuffer()?.let { capacity ->
                        currentCoroutineContext().ensureActive()
                        val count = minOf(bytes.size.toLong(), capacity.toLong(), pcm.dataBytes - sent)
                            .toInt().let { it - it % 2 }
                        check(count > 0 || sent == pcm.dataBytes) { "Codec input cannot hold a PCM sample" }
                        if (count > 0) {
                            input.require(count.toLong())
                            // One read returns at most one okio segment (8192 bytes): RA-18.
                            var read = 0
                            while (read < count) read += input.read(bytes, read, count - read)
                        }
                        val timestamp = sent / 2 * 1_000_000L / pcm.sampleRate
                        inputEnded = sent == pcm.dataBytes
                        codec.queueInput(bytes, count, timestamp, inputEnded)
                        sent += count
                        progressed = true
                    }
                }
                when (codec.drainOutput()) {
                    PreparedAacOutput.END -> {
                        check(inputEnded) { "Codec ended before all PCM was submitted" }
                        return@source codec.finish()
                    }
                    PreparedAacOutput.PROGRESS -> progressed = true
                    PreparedAacOutput.WAIT -> Unit
                }
                val now = nanoTime()
                if (progressed) lastProgress = now
                check(now - lastProgress < 10_000_000_000L) { "AAC codec stalled" }
            }
            @Suppress("UNREACHABLE_CODE")
            0L
        } }
    }
}

private val monotonicStart = TimeSource.Monotonic.markNow()

private fun monotonicNanos(): Long = monotonicStart.elapsedNow().inWholeNanoseconds
