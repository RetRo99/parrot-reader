package com.retro99.reader.ui.audiobook

import com.retro99.server.api.audio.ByteSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.FILE
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell

/** A downloaded audio file's bytes, for the chapter readers. */
@OptIn(ExperimentalForeignApi::class)
internal class IosFileByteSource private constructor(private val file: CPointer<FILE>, override val size: Long) : ByteSource {
    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || offset >= size || length <= 0) return ByteArray(0)
        val buffer = ByteArray(minOf(length.toLong(), size - offset).toInt())
        if (fseek(file, offset.convert(), SEEK_SET) != 0) return ByteArray(0)
        val read = buffer.usePinned { fread(it.addressOf(0), 1.convert(), buffer.size.convert(), file).toInt() }
        return if (read == buffer.size) buffer else buffer.copyOf(read)
    }

    override fun close() {
        fclose(file)
    }

    companion object {
        fun open(path: String): IosFileByteSource? {
            val file = fopen(path, "rb") ?: return null
            if (fseek(file, 0, SEEK_END) != 0) { fclose(file); return null }
            return IosFileByteSource(file, ftell(file).toLong())
        }
    }
}
