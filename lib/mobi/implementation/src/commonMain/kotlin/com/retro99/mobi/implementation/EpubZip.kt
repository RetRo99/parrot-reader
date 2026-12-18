package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiLimits

private val CRC = IntArray(256) { n ->
    var c = n
    repeat(8) { c = if (c and 1 != 0) (0xEDB88320.toInt() xor (c ushr 1)) else c ushr 1 }
    c
}

internal fun crc32(b: ByteArray, from: Int = 0, to: Int = b.size): Long {
    var c = -1
    for (i in from until to) c = CRC[(c xor b[i].toInt()) and 255] xor (c ushr 8)
    return (c.inv().toLong() and 0xffffffffL)
}

private const val STORED = 0
private const val DEFLATED = 8
private const val UTF8_NAMES = 0x0800
private const val JAN_1_1980 = 0x21 // every date is this one, so the same input gives the same bytes

/** A ZIP built in memory: compressed entry by entry, nothing held but the archive itself. */
internal class EpubZip(sizeHint: Long, tick: () -> Unit = {}) {
    // Above the output budget by the ZIP's own headers, at the most files it can list.
    private val out = Bytes(minOf(sizeHint, MobiLimits.MAX_OUTPUT_BYTES).toInt() + 64 * 1024, (MobiLimits.MAX_OUTPUT_BYTES + 16 * 1024 * 1024).toInt())
    private val deflater = Deflater(out, tick)

    private class Dir(val name: ByteArray, val method: Int, val crc: Long, val packedSize: Int, val size: Int, val offset: Int)

    private val dir = ArrayList<Dir>()

    private fun le16(v: Int) { out.add(v and 255); out.add((v ushr 8) and 255) }
    private fun le32(v: Long) { le16((v and 0xffff).toInt()); le16(((v ushr 16) and 0xffff).toInt()) }
    private fun patchLe32(at: Int, v: Int) { for (i in 0..3) out.array[at + i] = (v ushr (8 * i)).toByte() }

    private fun entry(name: String, method: Int, b: ByteArray, from: Int, to: Int, body: () -> Unit) {
        val nameBytes = name.encodeToByteArray()
        val crc = crc32(b, from, to)
        val offset = out.size
        le32(0x04034b50); le16(20); le16(UTF8_NAMES); le16(method); le16(0); le16(JAN_1_1980)
        le32(crc); le32(0); le32((to - from).toLong()); le16(nameBytes.size); le16(0)
        out.add(nameBytes)
        val start = out.size
        body()
        patchLe32(offset + 18, out.size - start)
        dir += Dir(nameBytes, method, crc, out.size - start, to - from, offset)
    }

    /** EPUB's first entry, which must be stored. */
    fun mimetype() {
        val b = "application/epub+zip".encodeToByteArray()
        entry("mimetype", STORED, b, 0, b.size) { out.add(b) }
    }

    fun add(name: String, b: ByteArray, from: Int = 0, to: Int = b.size, packed: Boolean = false) =
        entry(name, DEFLATED, b, from, to) { if (packed) deflater.storedBlocks(b, from, to) else deflater.deflate(b, from, to) }

    fun finish(): ByteArray {
        val dirStart = out.size
        for (d in dir) {
            le32(0x02014b50); le16(20); le16(20); le16(UTF8_NAMES); le16(d.method); le16(0); le16(JAN_1_1980)
            le32(d.crc); le32(d.packedSize.toLong()); le32(d.size.toLong()); le16(d.name.size)
            le16(0); le16(0); le16(0); le16(0); le32(0); le32(d.offset.toLong())
            out.add(d.name)
        }
        val dirSize = out.size - dirStart
        le32(0x06054b50); le16(0); le16(0); le16(dir.size); le16(dir.size)
        le32(dirSize.toLong()); le32(dirStart.toLong()); le16(0)
        return out.toByteArray()
    }
}
