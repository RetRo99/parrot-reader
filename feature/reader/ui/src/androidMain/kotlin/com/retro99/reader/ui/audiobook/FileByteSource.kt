package com.retro99.reader.ui.audiobook

import com.retro99.server.api.audio.ByteSource
import java.io.File
import java.io.RandomAccessFile

/** A downloaded audio file's bytes, for the chapter readers. */
internal class FileByteSource private constructor(private val file: RandomAccessFile) : ByteSource {
    override val size: Long = file.length()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || offset >= size || length <= 0) return ByteArray(0)
        file.seek(offset)
        val buffer = ByteArray(minOf(length.toLong(), size - offset).toInt())
        var read = 0
        while (read < buffer.size) {
            val n = file.read(buffer, read, buffer.size - read)
            if (n < 0) break
            read += n
        }
        return if (read == buffer.size) buffer else buffer.copyOf(read)
    }

    override fun close() = file.close()

    companion object {
        fun open(path: String): FileByteSource? = try {
            FileByteSource(RandomAccessFile(File(path), "r"))
        } catch (_: Exception) {
            null
        }
    }
}
