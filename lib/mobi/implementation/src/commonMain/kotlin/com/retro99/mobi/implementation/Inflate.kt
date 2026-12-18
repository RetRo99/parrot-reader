// The Huffman decoding here, the decode function above all, follows puff.c by Mark Adler (zlib,
// contrib/puff), ported to Kotlin and altered. Its notice:
//
// Copyright (C) 2002-2013 Mark Adler, all rights reserved
//
// This software is provided 'as-is', without any express or implied warranty. In no event will the
// author be held liable for any damages arising from the use of this software.
//
// Permission is granted to anyone to use this software for any purpose, including commercial
// applications, and to alter it and redistribute it freely, subject to the following restrictions:
//
// 1. The origin of this software must not be misrepresented; you must not claim that you wrote the
//    original software. If you use this software in a product, an acknowledgment in the product
//    documentation would be appreciated but is not required.
// 2. Altered source versions must be plainly marked as such, and must not be misrepresented as
//    being the original software.
// 3. This notice may not be removed or altered from any source distribution.
package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiLimits

private class Huffman(lengths: IntArray) {
    val count = IntArray(16)
    val symbols = IntArray(lengths.size)

    init {
        for (l in lengths) count[l]++
        count[0] = 0
        val offsets = IntArray(16)
        for (l in 1 until 15) offsets[l + 1] = offsets[l] + count[l]
        for (s in lengths.indices) if (lengths[s] != 0) symbols[offsets[lengths[s]]++] = s
    }
}

private val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
private val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
private val DIST_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
private val CODE_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

/** Decompresses zlib data (RFC 1950 and 1951). Throws on bad input. */
internal fun unzlib(input: ByteArray, unpacked: (Int) -> Unit = {}): ByteArray {
    if (input.size < 2) corrupt("Bad zlib data")
    val method = input[0].toInt() and 255
    val flags = input[1].toInt() and 255
    // Deflate, a window of at most 32 KiB, the header's own check, no preset dictionary.
    if (method and 15 != 8 || method shr 4 > 7 || (method * 256 + flags) % 31 != 0 || flags and 0x20 != 0) corrupt("Bad zlib header")
    return inflate(input, 2, unpacked) { out, end ->
        if (end + 4 > input.size) corrupt("Bad zlib data: no checksum")
        var stored = 0L
        for (i in 0..3) stored = (stored shl 8) or (input[end + i].toLong() and 255)
        if (stored != adler32(out)) corrupt("Bad zlib data: wrong checksum")
    }
}

private fun adler32(b: ByteArray): Long {
    var s1 = 1
    var s2 = 0
    for (x in b) {
        s1 = (s1 + (x.toInt() and 255)) % 65521
        s2 = (s2 + s1) % 65521
    }
    return (s2.toLong() shl 16) or s1.toLong()
}

/**
 * Decompresses the deflate stream at [start]; [check] sees the output and where the stream ended.
 * [grew] hears every byte the output buffer takes (its first size, then each doubling), as it
 * happens, so a stream cut or failing late has been charged for the work it did.
 */
internal fun inflate(input: ByteArray, start: Int = 0, grew: (Int) -> Unit = {}, check: (ByteArray, Int) -> Unit = { _, _ -> }): ByteArray {
    var pos = start
    var bitBuf = 0
    var bitCount = 0
    fun bits(n: Int): Int {
        while (bitCount < n) {
            if (pos >= input.size) corrupt("Bad zlib data")
            bitBuf = bitBuf or ((input[pos++].toInt() and 0xff) shl bitCount)
            bitCount += 8
        }
        val v = bitBuf and ((1 shl n) - 1)
        bitBuf = bitBuf ushr n
        bitCount -= n
        return v
    }
    fun decode(h: Huffman): Int {
        var code = 0
        var first = 0
        var index = 0
        for (l in 1..15) {
            code = code or bits(1)
            val c = h.count[l]
            if (code - c < first) return h.symbols[index + (code - first)]
            index += c
            first = (first + c) shl 1
            code = code shl 1
        }
        corrupt("Bad zlib data")
    }

    var out = ByteArray(minOf(maxOf(1024L, input.size * 3L), MobiLimits.MAX_RESOURCE_BYTES.toLong()).toInt())
    grew(out.size)
    var size = 0
    fun put(b: Byte) {
        if (size == out.size) {
            if (size >= MobiLimits.MAX_RESOURCE_BYTES) tooLarge("Inflates past ${MobiLimits.MAX_RESOURCE_BYTES} bytes")
            val bigger = minOf(size * 2, MobiLimits.MAX_RESOURCE_BYTES)
            grew(bigger - size)
            out = out.copyOf(bigger)
        }
        out[size++] = b
    }

    val fixedLit = Huffman(IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 })
    val fixedDist = Huffman(IntArray(30) { 5 })
    while (true) {
        val last = bits(1)
        when (bits(2)) {
            0 -> {
                bitBuf = 0
                bitCount = 0
                if (pos + 4 > input.size) corrupt("Bad zlib data")
                val len = (input[pos].toInt() and 0xff) or ((input[pos + 1].toInt() and 0xff) shl 8)
                pos += 4
                if (pos + len > input.size) corrupt("Bad zlib data")
                for (i in 0 until len) put(input[pos + i])
                pos += len
            }
            1 -> size = codes(fixedLit, fixedDist, ::decode, ::bits, ::put, { out }, { size })
            2 -> {
                val numLit = bits(5) + 257
                val numDist = bits(5) + 1
                val numCode = bits(4) + 4
                val lengths = IntArray(320)
                val codeLengths = IntArray(19)
                for (i in 0 until numCode) codeLengths[CODE_ORDER[i]] = bits(3)
                val lengthCode = Huffman(codeLengths)
                var i = 0
                while (i < numLit + numDist) {
                    val s = decode(lengthCode)
                    if (s < 16) { lengths[i++] = s; continue }
                    val prev = if (s == 16) { if (i == 0) corrupt("Bad zlib data"); lengths[i - 1] } else 0
                    val rep = when (s) { 16 -> 3 + bits(2); 17 -> 3 + bits(3); else -> 11 + bits(7) }
                    if (i + rep > numLit + numDist) corrupt("Bad zlib data")
                    repeat(rep) { lengths[i++] = prev }
                }
                val lit = Huffman(lengths.copyOfRange(0, numLit))
                val dist = Huffman(lengths.copyOfRange(numLit, numLit + numDist))
                size = codes(lit, dist, ::decode, ::bits, ::put, { out }, { size })
            }
            else -> corrupt("Bad zlib data")
        }
        if (last == 1) return out.copyOf(size).also { check(it, pos) }
    }
}

private fun codes(
    lit: Huffman,
    dist: Huffman,
    decode: (Huffman) -> Int,
    bits: (Int) -> Int,
    put: (Byte) -> Unit,
    out: () -> ByteArray,
    size: () -> Int,
): Int {
    while (true) {
        val s = decode(lit)
        if (s < 256) { put(s.toByte()); continue }
        if (s == 256) return size()
        if (s - 257 >= LENGTH_BASE.size) corrupt("Bad zlib data")
        val len = LENGTH_BASE[s - 257] + bits(LENGTH_EXTRA[s - 257])
        val d = decode(dist)
        if (d >= DIST_BASE.size) corrupt("Bad zlib data")
        val back = DIST_BASE[d] + bits(DIST_EXTRA[d])
        if (back > size()) corrupt("Bad zlib data")
        repeat(len) { put(out()[size() - back]) }
    }
}
