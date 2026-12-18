// Written from RFC 1951; the search constants below equal zlib's public level 6 defaults. Its notice:
//
// Copyright (C) 1995-2024 Jean-loup Gailly and Mark Adler
//
// This software is provided 'as-is', without any express or implied warranty. In no event will the
// authors be held liable for any damages arising from the use of this software.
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

private const val WINDOW = 1 shl 15
private const val WINDOW_MASK = WINDOW - 1
private const val HASH_SIZE = 1 shl 15
private const val MIN_MATCH = 3
private const val MAX_MATCH = 258
private const val NICE_MATCH = 128 // a match this long ends the search
private const val GOOD_MATCH = 8 // after a match this long the next search is shorter
private const val MAX_LAZY = 16 // after a match this long the next position is not searched
private const val MAX_CHAIN = 128
private const val TOO_FAR = 4096 // a 3-byte match this far back costs more than its literals
private const val BLOCK_SYMBOLS = 1 shl 15
private const val STORED_BLOCK = 65535
private const val END_OF_BLOCK = 256
private const val LIT_CODES = 286
private const val DIST_CODES = 30
private const val MATCH_FLAG = 1 shl 30

private val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
private val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
private val DIST_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
private val CODE_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
private val LENGTH_CODE = IntArray(MAX_MATCH + 1).also { t ->
    for (c in LENGTH_BASE.indices.reversed()) for (l in LENGTH_BASE[c] until (if (c == 28) 259 else LENGTH_BASE[c + 1])) t[l] = c
    t[258] = 28
}
private val DIST_LOW = IntArray(256).also { t -> for (d in 1..256) t[d - 1] = distSlow(d) }

private fun distSlow(d: Int): Int {
    var c = DIST_BASE.size - 1
    while (DIST_BASE[c] > d) c--
    return c
}

private fun distCode(d: Int): Int = if (d <= 256) DIST_LOW[d - 1] else distSlow(d)

/**
 * Lengths of a Huffman code for [freq], at most [limit] bits. Works only in integers, and ties
 * fall by symbol number, so it gives the same answer on every platform.
 */
internal fun codeLengths(freq: IntArray, limit: Int): IntArray {
    val lengths = IntArray(freq.size)
    // Rarest first, the symbol as tie-break: no two keys are equal, so any sort gives this order.
    val sorted = freq.indices.filter { freq[it] > 0 }.map { (freq[it].toLong() shl 16) or it.toLong() }.toLongArray().also { it.sort() }
    val n = sorted.size
    if (n == 0) return lengths
    if (n == 1) { lengths[(sorted[0] and 0xffff).toInt()] = 1; return lengths }
    // Two queues: leaves in order, and joined nodes, which arrive in order too.
    val weight = LongArray(2 * n - 1)
    val parent = IntArray(2 * n - 1)
    for (i in 0 until n) weight[i] = sorted[i] ushr 16
    var leaf = 0
    var node = n
    var next = n
    fun take(): Int = if (leaf < n && (node >= next || weight[leaf] <= weight[node])) leaf++ else node++
    while (next < 2 * n - 1) {
        val a = take()
        val b = take()
        weight[next] = weight[a] + weight[b]
        parent[a] = next
        parent[b] = next
        next++
    }
    val depth = IntArray(2 * n - 1)
    for (i in 2 * n - 3 downTo 0) depth[i] = depth[parent[i]] + 1
    // Kraft repair: longer codes for the rare, until the code fits again.
    val len = IntArray(n) { minOf(depth[it], limit) }
    val full = 1L shl limit
    var kraft = 0L
    for (l in len) kraft += 1L shl (limit - l)
    while (kraft > full) {
        var pick = -1
        for (i in 0 until n) if (len[i] < limit && (pick < 0 || len[i] > len[pick])) pick = i
        len[pick]++
        kraft -= 1L shl (limit - len[pick])
    }
    for (i in n - 1 downTo 0) {
        while (len[i] > 1 && kraft + (1L shl (limit - len[i])) <= full) {
            kraft += 1L shl (limit - len[i])
            len[i]--
        }
    }
    for (i in 0 until n) lengths[(sorted[i] and 0xffff).toInt()] = len[i]
    return lengths
}

/** Canonical codes for [lengths], bit-reversed as deflate writes them. */
private fun canonical(lengths: IntArray): IntArray {
    val count = IntArray(16)
    for (l in lengths) count[l]++
    count[0] = 0
    val next = IntArray(16)
    var code = 0
    for (l in 1..15) { code = (code + count[l - 1]) shl 1; next[l] = code }
    return IntArray(lengths.size) { s ->
        val l = lengths[s]
        if (l == 0) 0 else {
            val c = next[l]++
            var r = 0
            for (b in 0 until l) if (c and (1 shl b) != 0) r = r or (1 shl (l - 1 - b))
            r
        }
    }
}

/**
 * RFC 1951 compression, written here and not borrowed from a platform: the same bytes must come
 * out on the JVM, Native and Wasm. About what zlib's level 6 does. Holds its tables between
 * calls; each call makes one complete deflate stream in [out].
 */
internal class Deflater(private val out: Bytes, private val tick: () -> Unit = {}) {
    private val head = IntArray(HASH_SIZE)
    private val prev = IntArray(WINDOW)
    private val symbols = IntArray(BLOCK_SYMBOLS)
    private var symbolCount = 0
    private val litFreq = IntArray(LIT_CODES)
    private val distFreq = IntArray(DIST_CODES)
    private var bitBuf = 0L
    private var bitCount = 0
    private lateinit var src: ByteArray
    private var matchDist = 0

    private fun put(value: Int, bits: Int) {
        bitBuf = bitBuf or (value.toLong() shl bitCount)
        bitCount += bits
        while (bitCount >= 8) {
            out.add((bitBuf and 255).toInt())
            bitBuf = bitBuf ushr 8
            bitCount -= 8
        }
    }

    private fun align() {
        if (bitCount > 0) put(0, 8 - bitCount)
    }

    /** One deflate stream of stored blocks: valid, instant, and for data that will not shrink. */
    fun storedBlocks(b: ByteArray, from: Int, to: Int) {
        src = b
        storedRange(from, to, final = true)
    }

    private fun storedRange(from: Int, to: Int, final: Boolean) {
        var at = from
        do {
            val n = minOf(to - at, STORED_BLOCK)
            val last = final && at + n == to
            put(if (last) 1 else 0, 3)
            align()
            out.add(n and 255); out.add(n ushr 8)
            out.add(n.inv() and 255); out.add((n.inv() ushr 8) and 255)
            out.add(src, at, at + n)
            at += n
        } while (at < to)
    }

    private fun hash(i: Int): Int =
        ((src[i].toInt() and 255) xor ((src[i + 1].toInt() and 255) shl 5) xor ((src[i + 2].toInt() and 255) shl 10)) and (HASH_SIZE - 1)

    private fun insert(i: Int): Int {
        val h = hash(i)
        val candidate = head[h]
        prev[i and WINDOW_MASK] = candidate
        head[h] = i
        return candidate
    }

    /** The longest match for [pos] better than [atLeast]; its length, and [matchDist] set. */
    private fun longestMatch(first: Int, pos: Int, end: Int, atLeast: Int, start: Int): Int {
        var candidate = first
        var best = atLeast
        var chain = if (atLeast >= GOOD_MATCH) MAX_CHAIN / 4 else MAX_CHAIN
        val limit = minOf(MAX_MATCH, end - pos)
        val oldest = maxOf(start, pos - WINDOW + 1)
        while (candidate >= oldest && chain-- > 0) {
            if (best >= limit) break
            if (src[candidate + best] == src[pos + best] && src[candidate] == src[pos]) {
                var l = 0
                while (l < limit && src[candidate + l] == src[pos + l]) l++
                if (l > best) {
                    best = l
                    matchDist = pos - candidate
                    if (l >= NICE_MATCH) break
                }
            }
            val older = prev[candidate and WINDOW_MASK]
            if (older >= candidate) break
            candidate = older
        }
        return best
    }

    private fun literal(b: Byte) {
        val v = b.toInt() and 255
        symbols[symbolCount++] = v
        litFreq[v]++
    }

    private fun match(length: Int, dist: Int) {
        symbols[symbolCount++] = MATCH_FLAG or (length shl 16) or dist
        litFreq[257 + LENGTH_CODE[length]]++
        distFreq[distCode(dist)]++
    }

    fun deflate(b: ByteArray, from: Int, to: Int) {
        src = b
        head.fill(-1)
        var blockStart = from
        var pos = from
        var prevLength = 0
        var prevDist = 0
        var pendingLiteral = false
        while (pos < to) {
            var length = 0
            var dist = 0
            if (pos + MIN_MATCH <= to) {
                val candidate = insert(pos)
                if (prevLength < MAX_LAZY && candidate >= from) {
                    length = longestMatch(candidate, pos, to, maxOf(prevLength, MIN_MATCH - 1), from)
                    if (length <= maxOf(prevLength, MIN_MATCH - 1)) length = 0 else dist = matchDist
                    if (length == MIN_MATCH && dist > TOO_FAR) length = 0
                }
            }
            if (prevLength >= MIN_MATCH && length <= prevLength) {
                match(prevLength, prevDist)
                val stop = pos - 1 + prevLength
                val hashable = minOf(stop, to - MIN_MATCH + 1)
                var i = pos + 1
                while (i < hashable) insert(i++)
                pos = stop
                prevLength = 0
                pendingLiteral = false
            } else {
                if (pendingLiteral) literal(src[pos - 1])
                pendingLiteral = true
                prevLength = length
                prevDist = dist
                pos++
            }
            if (symbolCount == BLOCK_SYMBOLS) {
                val done = if (pendingLiteral) pos - 1 else pos
                block(blockStart, done, final = false)
                blockStart = done
            }
        }
        if (pendingLiteral) literal(src[to - 1])
        block(blockStart, to, final = true)
        align()
    }

    private fun block(from: Int, to: Int, final: Boolean) {
        tick()
        litFreq[END_OF_BLOCK]++
        val lit = codeLengths(litFreq, 15)
        // Deflate wants at least one distance code, and some inflaters at least two.
        if (distFreq.count { it > 0 } < 2) { if (distFreq[0] == 0) distFreq[0] = 1 else distFreq[1] = 1 }
        val dist = codeLengths(distFreq, 15)
        val numLit = maxOf(257, lit.indexOfLast { it > 0 } + 1)
        val numDist = maxOf(1, dist.indexOfLast { it > 0 } + 1)
        val all = lit.copyOf(numLit) + dist.copyOf(numDist)
        // Run-length form of the two code tables: 16 repeats the last, 17 and 18 repeat zero.
        val rle = IntArray(all.size)
        val rleExtra = IntArray(all.size)
        var rleCount = 0
        val clFreq = IntArray(19)
        fun emit(code: Int, extra: Int) { rle[rleCount] = code; rleExtra[rleCount++] = extra; clFreq[code]++ }
        var i = 0
        while (i < all.size) {
            val v = all[i]
            var run = 1
            while (i + run < all.size && all[i + run] == v) run++
            i += run
            if (v == 0) {
                while (run >= 11) { val n = minOf(run, 138); emit(18, n - 11); run -= n }
                if (run >= 3) { emit(17, run - 3); run = 0 }
            } else {
                emit(v, 0); run--
                while (run >= 3) { val n = minOf(run, 6); emit(16, n - 3); run -= n }
            }
            repeat(run) { emit(v, 0) }
        }
        val cl = codeLengths(clFreq, 7)
        var numCl = 19
        while (numCl > 4 && cl[CODE_ORDER[numCl - 1]] == 0) numCl--

        var bits = 3L + 5 + 5 + 4 + numCl * 3L
        for (s in 0 until 19) bits += clFreq[s].toLong() * (cl[s] + (when (s) { 16 -> 2; 17 -> 3; 18 -> 7; else -> 0 }))
        for (s in 0 until LIT_CODES) bits += litFreq[s].toLong() * (lit[s] + if (s > 256) LENGTH_EXTRA[s - 257] else 0)
        for (s in 0 until DIST_CODES) bits += distFreq[s].toLong() * (dist[s] + DIST_EXTRA[s])
        val storedBits = (to - from) * 8L + 40L * maxOf(1, (to - from + STORED_BLOCK - 1) / STORED_BLOCK)

        if (bits >= storedBits) {
            storedRange(from, to, final)
        } else {
            put(if (final) 1 else 0, 1)
            put(2, 2)
            put(numLit - 257, 5)
            put(numDist - 1, 5)
            put(numCl - 4, 4)
            for (j in 0 until numCl) put(cl[CODE_ORDER[j]], 3)
            val clCodes = canonical(cl)
            for (j in 0 until rleCount) {
                val s = rle[j]
                put(clCodes[s], cl[s])
                when (s) { 16 -> put(rleExtra[j], 2); 17 -> put(rleExtra[j], 3); 18 -> put(rleExtra[j], 7) }
            }
            val litCodes = canonical(lit)
            val distCodes = canonical(dist)
            for (j in 0 until symbolCount) {
                val s = symbols[j]
                if (s and MATCH_FLAG == 0) {
                    put(litCodes[s], lit[s])
                } else {
                    val length = (s ushr 16) and 0x1ff
                    val d = s and 0xffff
                    val lc = LENGTH_CODE[length]
                    put(litCodes[257 + lc], lit[257 + lc])
                    put(length - LENGTH_BASE[lc], LENGTH_EXTRA[lc])
                    val dc = distCode(d)
                    put(distCodes[dc], dist[dc])
                    put(d - DIST_BASE[dc], DIST_EXTRA[dc])
                }
            }
            put(litCodes[END_OF_BLOCK], lit[END_OF_BLOCK])
        }
        symbolCount = 0
        litFreq.fill(0)
        distFreq.fill(0)
    }
}
