package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlinx.coroutines.CancellationException
import okio.EOFException
import okio.FileSystem
import okio.Path
import okio.use

internal data class PreparedPcmWav(val sampleRate: Int, val dataOffset: Long, val dataBytes: Long) {
    val durationMs: Long get() = dataBytes * 1_000 / (sampleRate * 2L)

    companion object {
        /** Read chunk headers only, never allocate based on an untrusted chunk length. */
        fun read(file: Path): PreparedPcmWav? = try {
            systemFileSystem.openReadOnly(file).use { source ->
                val length = source.size()
                var position = 0L
                fun bytes(count: Int): ByteArray {
                    val bytes = ByteArray(count)
                    var read = 0
                    while (read < count) {
                        val n = source.read(position + read, bytes, read, count - read)
                        if (n <= 0) throw EOFException()
                        read += n
                    }
                    position += count
                    return bytes
                }
                fun le(bytes: ByteArray): Long = bytes.foldIndexed(0L) { index, value, byte -> value or ((byte.toLong() and 0xff) shl (8 * index)) }
                fun uint(): Long = le(bytes(4))
                fun ushort(): Int = le(bytes(2)).toInt()
                fun tag(): String = bytes(4).decodeToString()
                if (length < 12 || tag() != "RIFF") return null
                val end = uint() + 8
                if (end > length || end < 12 || tag() != "WAVE") return null
                var sampleRate: Int? = null
                var dataOffset: Long? = null
                var dataBytes = 0L
                while (position + 8 <= end) {
                    val id = tag()
                    val size = uint()
                    val body = position
                    if (size > end - body) return null
                    when (id) {
                        "fmt " -> {
                            if (size < 16 || ushort() != 1 || ushort() != 1) return null
                            val rate = uint()
                            val byteRate = uint()
                            val alignment = ushort()
                            val bits = ushort()
                            if (rate == 0L || rate > Int.MAX_VALUE || byteRate != rate * 2 ||
                                alignment != 2 || bits != 16
                            ) return null
                            sampleRate = rate.toInt()
                        }
                        "data" -> {
                            if (size == 0L || size % 2 != 0L || dataOffset != null) return null
                            dataOffset = body
                            dataBytes = size
                        }
                    }
                    val next = body + size + (size and 1)
                    if (next > end) return null
                    position = next
                }
                if (position != end) return null
                PreparedPcmWav(sampleRate ?: return null, dataOffset ?: return null, dataBytes)
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal class TtsPreparedAudioEncoderCore(
    private val encodePcm: suspend (Path, PreparedPcmWav, Path) -> Long,
) : TtsPreparedAudioEncoder {
    override suspend fun encode(wav: Path, output: Path): PreparedAudioEncoding {
        var temporary: Path? = null
        return try {
            if (wav.canonicalOrMissing() == output.canonicalOrMissing() || output.exists()) {
                return PreparedAudioEncoding.Failure
            }
            val pcm = PreparedPcmWav.read(wav) ?: return PreparedAudioEncoding.Failure
            val parent = output.canonicalOrMissing().parent ?: return PreparedAudioEncoding.Failure
            if (!parent.isDirectory()) return PreparedAudioEncoding.Failure
            val staging = createTempFile("prepared-", ".part", parent)
            temporary = staging
            val durationMs = encodePcm(wav, pcm, staging)
            if (durationMs <= 0 || staging.length() == 0L) return PreparedAudioEncoding.Failure
            // Same-directory atomic move: no copy fallback that could expose half a clip.
            systemFileSystem.atomicMove(staging, output)
            PreparedAudioEncoding.Success(output, durationMs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PreparedAudioEncoding.Failure
        } finally {
            temporary?.deleteQuietly()
        }
    }
}
