package com.retro99.mobi.api

/** Tells the MOBI family from its first bytes, without reading the file. */
object MobiFile {
    /** How many leading bytes [isMobiFamily] needs: a Palm database has its type at offset 60. */
    const val HEADER_BYTES: Int = 68

    /**
     * True for anything that belongs to [MobiConverter], refused formats too (KFX, Topaz,
     * TEXtREAd), so a person gets the reason and not "this is not a book". A true here does
     * not promise a conversion.
     */
    fun isMobiFamily(header: ByteArray): Boolean =
        header.startsWith(TOPAZ) || header.startsWith(KFX_DRM) || isKfx(header) ||
            PALM_TYPES.any { header.hasAt(PALM_TYPE_OFFSET, it) }

    /**
     * KFX's container: "CONT", then a little-endian version and header length. Past the first
     * four bytes a text file that happens to start "CONTENTS" has letters, not those small numbers.
     */
    fun isKfx(header: ByteArray): Boolean {
        fun u8(i: Int) = header[i].toInt() and 255
        if (header.size < 10 || !header.startsWith(KFX)) return false
        val version = u8(4) or (u8(5) shl 8)
        val length = u8(6) or (u8(7) shl 8) or (u8(8) shl 16) or (u8(9) shl 24)
        return version in 1..2 && length >= KFX_HEADER_MIN
    }

    internal val TOPAZ = "TPZ".encodeToByteArray()
    private val KFX = "CONT".encodeToByteArray()
    private const val KFX_HEADER_MIN = 18
    internal val KFX_DRM = byteArrayOf(0xea.toByte()) + "DRMION".encodeToByteArray() + byteArrayOf(0xee.toByte())
    private const val PALM_TYPE_OFFSET = 60
    private val PALM_TYPES = listOf("BOOKMOBI".encodeToByteArray(), "TEXtREAd".encodeToByteArray())

    private fun ByteArray.startsWith(prefix: ByteArray) = hasAt(0, prefix)

    private fun ByteArray.hasAt(offset: Int, bytes: ByteArray) =
        size >= offset + bytes.size && bytes.indices.all { this[offset + it] == bytes[it] }
}
