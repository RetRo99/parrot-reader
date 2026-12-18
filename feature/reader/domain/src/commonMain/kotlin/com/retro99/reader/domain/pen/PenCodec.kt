package com.retro99.reader.domain.pen

/** The stored form of a stroke's points: float32 bit patterns, big endian, 4 bytes each. */
object PenCodec {
    fun encode(points: FloatArray): ByteArray {
        val bytes = ByteArray(points.size * 4)
        points.forEachIndexed { i, value ->
            val bits = value.toRawBits()
            for (k in 0 until 4) bytes[i * 4 + k] = (bits ushr (24 - 8 * k)).toByte()
        }
        return bytes
    }

    /** The points back; a trailing partial float or a lone x without its y is dropped. */
    fun decode(bytes: ByteArray): FloatArray {
        val count = bytes.size / 8 * 2
        return FloatArray(count) { i ->
            var bits = 0
            for (k in 0 until 4) bits = (bits shl 8) or (bytes[i * 4 + k].toInt() and 0xFF)
            Float.fromBits(bits)
        }
    }
}
