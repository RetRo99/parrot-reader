package com.retro99.reader.ui.m4b

import java.io.File
import java.io.RandomAccessFile

/**
 * Appends [udta] to the file's `moov` atom, which MediaMuxer writes last, after `mdat`: nothing in the file
 * moves, so no sample offset changes. Throws when `moov` is not the last atom or itself has a 64-bit size.
 */
fun appendToMoov(file: File, udta: ByteArray) {
    RandomAccessFile(file, "rw").use { raf ->
        var offset = 0L
        val length = raf.length()
        while (offset + 8 <= length) {
            raf.seek(offset)
            var size = raf.readInt().toLong() and 0xFFFFFFFFL
            val name = ByteArray(4).also { raf.readFully(it) }.decodeToString()
            // MediaMuxer writes a big mdat with a 64-bit size (size field 1, the real size after the name).
            if (size == 1L) {
                check(name != "moov") { "moov with a 64-bit size" }
                size = raf.readLong()
            }
            check(size >= 8) { "Unsupported atom size $size for $name" }
            if (name == "moov") {
                check(offset + size == length) { "moov is not the last atom" }
                raf.seek(length)
                raf.write(udta)
                raf.seek(offset)
                raf.writeInt((size + udta.size).toInt())
                return
            }
            offset += size
        }
        error("no moov atom")
    }
}
