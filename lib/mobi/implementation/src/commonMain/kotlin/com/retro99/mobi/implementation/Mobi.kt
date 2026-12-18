// Ported from foliate-js mobi.js (https://github.com/johnfactotum/foliate-js).
//
// MIT License. Copyright (c) 2022 John Factotum
//
// Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
// associated documentation files (the "Software"), to deal in the Software without restriction,
// including without limitation the rights to use, copy, modify, merge, publish, distribute,
// sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all copies or
// substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
// NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
// NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
// DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT
// OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFile
import com.retro99.mobi.api.MobiLimits
import kotlin.coroutines.cancellation.CancellationException

internal class MobiError(val failure: MobiFailure, message: String) : Exception(message)

internal fun corrupt(why: String): Nothing = throw MobiError(MobiFailure.Corrupt, why)
internal fun tooLarge(why: String): Nothing = throw MobiError(MobiFailure.TooLarge, why)

internal fun checkSectionSize(n: Long) {
    if (n > MobiLimits.MAX_SECTION_BYTES) tooLarge("Section over ${MobiLimits.MAX_SECTION_BYTES} bytes")
}

internal const val NONE = 0xffffffffL

internal fun ByteArray.u8(i: Int): Int = if (i in indices) this[i].toInt() and 255 else corrupt("read past end")
internal fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
internal fun ByteArray.u32(i: Int): Long = (u16(i).toLong() shl 16) or u16(i + 2).toLong()
internal fun ByteArray.ascii(from: Int, n: Int): String =
    if (from < 0 || from + n > size) corrupt("read past end") else CharArray(n) { (this[from + it].toInt() and 255).toChar() }.concatToString()
internal fun ByteArray.slice2(from: Int, to: Int): ByteArray {
    if (from < 0 || to > size || from > to) corrupt("bad range $from..$to of $size")
    return copyOfRange(from, to)
}

/** Growing byte buffer; going past [limit] refuses the book. */
internal class Bytes(capacity: Int = 8192, private val limit: Int = Int.MAX_VALUE) {
    var array = ByteArray(capacity)
    var size = 0
    private fun room(n: Int) {
        if (size + n <= array.size) return
        if (size.toLong() + n > limit) tooLarge("Over $limit bytes")
        array = array.copyOf(minOf(maxOf(array.size.toLong() * 2, size.toLong() + n), limit.toLong()).toInt())
    }
    fun add(b: Int) { room(1); array[size++] = b.toByte() }
    fun add(a: ByteArray, from: Int = 0, to: Int = a.size) { room(to - from); a.copyInto(array, size, from, to); size += to - from }
    fun toByteArray() = array.copyOf(size)
}

private val CP1252 = "€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008DŽ\u008F\u0090‘’“”•–—˜™š›œ\u009DžŸ"

internal fun decodeText(bytes: ByteArray, encoding: Long): String = when (encoding) {
    1252L -> CharArray(bytes.size) {
        val b = bytes[it].toInt() and 255
        if (b in 0x80..0x9f) CP1252[b - 0x80] else b.toChar()
    }.concatToString()
    else -> bytes.decodeToString()
}

internal class Exth {
    var creators = mutableListOf<String>()
    var publisher: String? = null
    var description: String? = null
    var subjects = mutableListOf<String>()
    var date: String? = null
    var rights: String? = null
    var title: String? = null
    var languages = mutableListOf<String>()
    var boundary = NONE
    var coverOffset = NONE
    var thumbnailOffset = NONE
    var fixedLayout: String? = null
    var dictionary = false
}

internal fun readExth(buf: ByteArray, from: Int, encoding: Long): Exth {
    if (buf.ascii(from, 4) != "EXTH") corrupt("Invalid EXTH header")
    val count = buf.u32(from + 8)
    if (count > MobiLimits.MAX_EXTH_RECORDS) tooLarge("$count EXTH records")
    val e = Exth()
    var offset = from + 12
    fun uint(data: ByteArray) = if (data.size >= 4) data.u32(0) else NONE
    for (i in 0 until count) {
        val type = buf.u32(offset).toInt()
        val length = buf.u32(offset + 4).toInt()
        if (length < 8) corrupt("Bad EXTH record")
        val data = buf.slice2(offset + 8, offset + length)
        fun text() = decodeText(data, encoding)
        when (type) {
            100 -> e.creators += text()
            101 -> e.publisher = text()
            103 -> e.description = text()
            105 -> e.subjects += text()
            106 -> e.date = text()
            109 -> e.rights = text()
            121 -> e.boundary = uint(data)
            122 -> e.fixedLayout = text()
            201 -> e.coverOffset = uint(data)
            202 -> e.thumbnailOffset = uint(data)
            503 -> e.title = text()
            531, 532 -> e.dictionary = true
            524 -> e.languages += text()
        }
        offset += length
    }
    return e
}

private val MOBI_LANG = mapOf(
    1 to "ar", 2 to "bg", 3 to "ca", 4 to "zh", 5 to "cs", 6 to "da", 7 to "de", 8 to "el", 9 to "en", 10 to "es",
    11 to "fi", 12 to "fr", 13 to "he", 14 to "hu", 15 to "is", 16 to "it", 17 to "ja", 18 to "ko", 19 to "nl",
    20 to "no", 21 to "pl", 22 to "pt", 23 to "rm", 24 to "ro", 25 to "ru", 26 to "hr", 27 to "sk", 28 to "sq",
    29 to "sv", 30 to "th", 31 to "tr", 32 to "ur", 33 to "id", 34 to "uk", 35 to "be", 36 to "sl", 37 to "et",
    38 to "lv", 39 to "lt", 41 to "fa", 42 to "vi", 43 to "hy", 44 to "az", 45 to "eu", 47 to "mk", 54 to "af",
    55 to "ka", 56 to "fo", 57 to "hi", 58 to "mt", 62 to "ms", 63 to "kk", 65 to "sw", 69 to "bn", 73 to "ta",
    82 to "cy", 83 to "gl",
)

internal class Header(buf: ByteArray) {
    val compression = buf.u16(0)
    val textLength = buf.u32(4)
    val numTextRecords = buf.u16(8)
    val encryption = buf.u16(12)
    val length: Int
    val encoding: Long
    val uid: Long
    val version: Long
    val title: ByteArray
    val language: String?
    val resourceStart: Long
    val huffcdic: Long
    val numHuffcdic: Long
    val exth: Exth?
    val trailingFlags: Long
    val orthographicIndex: Long
    val indx: Long
    val fdst: Long
    val frag: Long
    val skel: Long

    init {
        // A protected book has to be refused before anything else in it is trusted.
        if (encryption != 0) throw MobiError(MobiFailure.Drm, "Encrypted (type $encryption)")
        if (buf.ascii(16, 4) != "MOBI") corrupt("Missing MOBI header")
        length = buf.u32(20).toInt()
        encoding = buf.u32(28)
        uid = buf.u32(32)
        version = buf.u32(36)
        orthographicIndex = buf.u32(40)
        val titleOffset = buf.u32(84).toInt()
        title = buf.slice2(titleOffset, titleOffset + buf.u32(88).toInt())
        language = MOBI_LANG[buf.u8(95)]
        resourceStart = buf.u32(108)
        huffcdic = buf.u32(112)
        numHuffcdic = buf.u32(116)
        exth = if (buf.u32(128) and 0x40L != 0L) readExth(buf, length + 16, encoding) else null
        // Older headers stop before these fields; the offsets would read something else.
        trailingFlags = if (length >= 228) buf.u32(240) else 0
        indx = if (length >= 232) buf.u32(244) else NONE
        fdst = if (version >= 8) buf.u32(192) else NONE
        frag = if (version >= 8) buf.u32(248) else NONE
        skel = if (version >= 8) buf.u32(252) else NONE
    }
}

/**
 * One conversion's whole budgets, against what a file asks for whatever way it asks: see
 * [MobiLimits.MAX_READ_BYTES], [MobiLimits.MAX_OUTPUT_BYTES], [MobiLimits.MAX_WORK]. Each charge
 * comes before the thing charged. [checkpoint] may throw, and that is how a caller stops a run.
 */
internal class Budget(private val checkpoint: () -> Unit = {}) {
    var read = 0L
        private set
    var output = 0L
        private set
    var work = 0L
        private set
    private var sinceCheck = 0L

    fun check() = checkpoint()

    private fun ticked(n: Long) {
        sinceCheck += n
        if (sinceCheck >= CHECK_EVERY) { sinceCheck = 0; checkpoint() }
    }

    fun read(n: Int) {
        read += n
        if (read > MobiLimits.MAX_READ_BYTES) tooLarge("Over ${MobiLimits.MAX_READ_BYTES} bytes read from the file")
        ticked(n.toLong())
    }

    fun output(n: Long) {
        output += n
        if (output > MobiLimits.MAX_OUTPUT_BYTES) tooLarge("EPUB over ${MobiLimits.MAX_OUTPUT_BYTES} bytes")
        ticked(n)
    }

    fun work(n: Long) {
        work += n
        if (work > MobiLimits.MAX_WORK) tooLarge("Over ${MobiLimits.MAX_WORK} steps of work")
        ticked(n)
    }

    private companion object {
        const val CHECK_EVERY = 1L shl 16
    }
}

internal class Pdb(val file: ByteArray, val budget: Budget = Budget()) {
    val closed = file.size >= 4 && file.u32(file.size - 4) == 0xe98e0d0aL
    val numRecords = file.u16(76).also { if (it > MobiLimits.MAX_RECORDS) tooLarge("$it records") }
    private val offsets = IntArray(numRecords + 1) { i ->
        if (i == numRecords) file.size else file.u32(78 + i * 8).also { if (it > file.size) corrupt("Record past end of file") }.toInt()
    }
    // Real files keep their records in order, so each byte belongs to one record and the budget holds.
    init {
        for (i in 1..numRecords) if (offsets[i] < offsets[i - 1]) corrupt("Record offsets out of order")
    }

    fun record(i: Int): ByteArray {
        val from = from(i)
        budget.read(to(i) - from)
        return file.slice2(from, to(i))
    }
    fun from(i: Int): Int {
        if (i !in 0 until numRecords) corrupt("Record index out of bounds")
        return offsets[i]
    }
    fun to(i: Int): Int = offsets[i + 1]
}

private fun varLen(a: ByteArray, from: Int): Pair<Int, Int> {
    var value = 0
    var length = 0
    // Throws past the end of the record, where upstream can loop forever; cncx padding ends short.
    if (from >= a.size) corrupt("read past end")
    for (i in from until minOf(from + 4, a.size)) {
        val b = a.u8(i)
        value = (value shl 7) or (b and 0x7f)
        length++
        if (b and 0x80 != 0) break
    }
    return value to length
}

private fun varLenFromEnd(a: ByteArray, end: Int): Int {
    var value = 0
    for (i in maxOf(0, end - 4) until end) {
        val b = a[i].toInt() and 255
        if (b and 0x80 != 0) value = 0
        value = (value shl 7) or (b and 0x7f)
    }
    return value
}

private fun countBits(x: Long): Int = x.countOneBits()

private fun palmDoc(a: ByteArray, end: Int, out: Bytes) {
    val start = out.size
    var i = 0
    while (i < end) {
        val b = a[i++].toInt() and 255
        when {
            b == 0 -> out.add(0)
            b <= 8 -> {
                val to = minOf(i + b, end)
                out.add(a, i, to)
                i = to
            }
            b <= 0x7f -> out.add(b)
            b <= 0xbf -> {
                if (i >= end) return
                val bytes = (b shl 8) or (a[i++].toInt() and 255)
                val distance = (bytes and 0x3fff) ushr 3
                val length = (bytes and 7) + 3
                if (distance == 0 || distance > out.size - start) corrupt("Bad PalmDOC distance")
                repeat(length) { out.add(out.array[out.size - distance].toInt()) }
            }
            else -> { out.add(32); out.add(b xor 0x80) }
        }
    }
}

private class Huff(header: Header, record: (Int) -> ByteArray, private val text: Bytes) {
    private val found = BooleanArray(256)
    private val codeLen = IntArray(256)
    private val value1 = LongArray(256)
    private val min = LongArray(33)
    private val max = LongArray(33)
    private val dict = ArrayList<ByteArray>()
    private val done = ArrayList<Boolean>()
    private var dictBytes = 0L
    private var unfolded = 0L // a small dictionary can unfold without end, each entry a level larger

    init {
        val huffcdic = header.huffcdic.toInt()
        val huff = record(huffcdic)
        if (huff.ascii(0, 4) != "HUFF") corrupt("Invalid HUFF record")
        val offset1 = huff.u32(8).toInt()
        val offset2 = huff.u32(12).toInt()
        for (i in 0 until 256) {
            val x = huff.u32(offset1 + i * 4)
            found[i] = x and 0x80L != 0L
            codeLen[i] = (x and 0x1f).toInt()
            value1[i] = x ushr 8
        }
        for (i in 0 until 32) {
            min[i + 1] = huff.u32(offset2 + i * 8)
            max[i + 1] = huff.u32(offset2 + i * 8 + 4)
        }
        var i = 1
        while (i < header.numHuffcdic) {
            val r = record(huffcdic + i)
            if (r.ascii(0, 4) != "CDIC") corrupt("Invalid CDIC record")
            val length = r.u32(4).toInt()
            val numEntries = r.u32(8)
            val n = minOf(1L shl r.u32(12).toInt(), numEntries - dict.size).toInt()
            for (e in 0 until n) {
                val offset = r.u16(length + e * 2)
                val x = r.u16(length + offset)
                // Entries may share their bytes in the file, and not in memory: count before copying.
                dictBytes += (x and 0x7fff) + 32
                if (dictBytes > MobiLimits.MAX_HUFF_DICTIONARY_BYTES) tooLarge("HUFF dictionary over ${MobiLimits.MAX_HUFF_DICTIONARY_BYTES} bytes")
                dict += r.slice2(length + offset + 2, length + offset + 2 + (x and 0x7fff))
                done += x and 0x8000 != 0
            }
            i++
        }
    }

    private fun bits32(a: ByteArray, from: Int): Long {
        val startByte = from ushr 3
        var v = 0L
        for (i in startByte..startByte + 4) v = (v shl 8) or (if (i < a.size) (a[i].toLong() and 255) else 0L)
        return (v ushr (8 - (from and 7))) and 0xffffffffL
    }

    fun decompress(a: ByteArray, end: Int, depth: Int = 0): ByteArray {
        // Upstream has no limit here: a crafted dictionary would recurse without end.
        if (depth > MobiLimits.MAX_NESTING) corrupt("HUFF recursion too deep")
        val out = Bytes(4096)
        val bitLength = end.toLong() * 8
        var i = 0L
        while (i < bitLength) {
            val bits = bits32(a, i.toInt())
            val top = (bits ushr 24).toInt()
            var cl = codeLen[top]
            var value = value1[top]
            if (cl == 0) corrupt("Bad HUFF code")
            if (!found[top]) {
                while (cl <= 32 && (bits ushr (32 - cl)) < min[cl]) cl++
                if (cl > 32) corrupt("Bad HUFF code")
                value = max[cl]
            }
            i += cl
            if (i > bitLength) break
            val code = (value - (bits ushr (32 - cl))).toInt()
            if (code !in dict.indices) corrupt("Bad HUFF code")
            if (!done[code]) {
                dict[code] = decompress(dict[code], dict[code].size, depth + 1)
                done[code] = true
                unfolded += dict[code].size
                if (unfolded + text.size > MobiLimits.MAX_TEXT_BYTES) tooLarge("HUFF dictionary unfolds too far")
            }
            out.add(dict[code])
            if (out.size > 1 shl 20) corrupt("HUFF record too large")
        }
        return out.toByteArray()
    }
}

internal class IndexEntry(val name: String, val tags: Map<Int, List<Int>>)
internal class IndexData(val table: List<IndexEntry>, val cncx: Map<Int, String>)

/** One half of a file: the only half, or the MOBI6 or KF8 half of a dual file. */
internal class Part(val pdb: Pdb, val start: Int, val header: Header, private val resourceStart: Long) {
    private val multibyte = header.trailingFlags and 1L != 0L
    private val numTrailing = countBits(header.trailingFlags ushr 1)
    private var inflated = 0L

    fun record(i: Int) = pdb.record(start + i)

    init {
        if (header.compression !in listOf(1, 2, 17480)) throw MobiError(MobiFailure.Unsupported, "Unknown compression type ${header.compression}")
    }

    private fun textRecord(i: Int, out: Bytes, huff: Lazy<Huff>) {
        val a = record(i + 1)
        var end = a.size
        repeat(numTrailing) {
            end -= varLenFromEnd(a, end)
            if (end < 0) corrupt("Bad trailing entry")
        }
        if (multibyte) {
            if (end <= 0) corrupt("Bad trailing entry")
            end -= (a[end - 1].toInt() and 3) + 1
            if (end < 0) corrupt("Bad trailing entry")
        }
        when (header.compression) {
            1 -> out.add(a, 0, end)
            2 -> palmDoc(a, end, out)
            else -> out.add(huff.value.decompress(a, end))
        }
    }

    fun allText(): ByteArray {
        if (header.numTextRecords > pdb.numRecords - start - 1) corrupt("${header.numTextRecords} text records in a file of ${pdb.numRecords}")
        val out = Bytes(minOf(header.numTextRecords * 4096 + 1024, MobiLimits.MAX_TEXT_BYTES), MobiLimits.MAX_TEXT_BYTES)
        val huff = lazy { Huff(header, { pdb.record(start + it) }, out) }
        for (i in 0 until header.numTextRecords) {
            pdb.budget.check()
            textRecord(i, out, huff)
        }
        if (!pdb.closed && out.size < header.textLength) corrupt("File is cut short: the text stops early")
        return out.toByteArray()
    }

    fun decode(b: ByteArray) = decodeText(b, header.encoding)

    /** Null for media (see Report.fontsDropped), a font that will not decode, or a record that is not usable. */
    fun resource(index: Int): Slice? {
        val abs = resourceStart.toInt() + index
        if (abs !in 0 until pdb.numRecords) return null
        val from = pdb.from(abs)
        val to = pdb.to(abs)
        if (to - from < 4) return null
        if (to - from > MobiLimits.MAX_RESOURCE_BYTES) tooLarge("Resource $index is ${to - from} bytes")
        return when (pdb.file.ascii(from, 4)) {
            "FONT" -> font(pdb.record(abs))
            "VIDE", "AUDI" -> null // shortcut: media is dropped, until someone asks for audio books in MOBI
            else -> Slice(pdb.file, from, to)
        }
    }

    // Charged as soon as the size is known: a font that then fails its checksum has cost as much.
    private fun unpacked(n: Int) {
        inflated += n
        if (inflated > MobiLimits.MAX_INFLATED_BYTES) tooLarge("Fonts unpack to $inflated bytes")
    }

    private fun font(buf: ByteArray): Slice? = try {
        val data = decodeFont(buf)
        Slice(data, 0, data.size)
    } catch (e: MobiError) {
        if (e.failure == MobiFailure.TooLarge) throw e
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // bad offsets of one font lose that font, not the book
    }

    private fun decodeFont(buf: ByteArray): ByteArray {
        val flags = buf.u32(8).toInt()
        val dataStart = buf.u32(12).toInt()
        val keyLength = buf.u32(16).toInt()
        val keyStart = buf.u32(20).toInt()
        val data = buf.copyOfRange(dataStart, buf.size)
        if (flags and 2 != 0 && keyLength > 0) {
            val key = buf.copyOfRange(keyStart, keyStart + keyLength)
            for (i in 0 until minOf(if (keyLength == 16) 1024 else 1040, data.size)) {
                data[i] = (data[i].toInt() xor key[i % keyLength].toInt()).toByte()
            }
        }
        return if (flags and 1 != 0) unzlib(data, ::unpacked) else data.also { unpacked(it.size) }
    }

    fun index(indxIndex: Int): IndexData {
        val indxRecord = record(indxIndex)
        if (indxRecord.ascii(0, 4) != "INDX") corrupt("Invalid INDX record")
        val headerLength = indxRecord.u32(4).toInt()
        val numRecords = indxRecord.u32(24).toInt()
        val encoding = indxRecord.u32(28)
        val numCncx = indxRecord.u32(52).toInt()
        if (indxRecord.ascii(headerLength, 4) != "TAGX") corrupt("Invalid TAGX section")
        val tagxLength = indxRecord.u32(headerLength + 4).toInt()
        val numControlBytes = indxRecord.u32(headerLength + 8).toInt()
        if (tagxLength < 12 || headerLength.toLong() + tagxLength > indxRecord.size) corrupt("TAGX longer than its record")
        val numTags = (tagxLength - 12) / 4
        if (numTags > MobiLimits.MAX_INDEX_TAGS) tooLarge("Index of $numTags tags")
        val tagTable = List(numTags) { i ->
            val o = headerLength + 12 + i * 4
            intArrayOf(indxRecord.u8(o), indxRecord.u8(o + 1), indxRecord.u8(o + 2), indxRecord.u8(o + 3))
        }

        // Entries can share one offset and an entry holds up to 255 x 255 values, so the record's
        // size says little: everything is counted before it is kept.
        var entryCount = 0L
        var valueCount = 0L
        fun oneValue() {
            if (++valueCount > MobiLimits.MAX_INDEX_VALUES) tooLarge("Index of over ${MobiLimits.MAX_INDEX_VALUES} values")
        }

        val cncx = HashMap<Int, String>()
        var cncxRecordOffset = 0
        for (i in 0 until numCncx) {
            val r = record(indxIndex + numRecords + i + 1)
            var pos = 0
            while (pos < r.size) {
                val index = pos
                val (value, length) = varLen(r, pos)
                pos += length
                val end = minOf(pos + value, r.size)
                oneValue()
                cncx[cncxRecordOffset + index] = decodeText(r.slice2(pos, end), encoding)
                pos += value
            }
            cncxRecordOffset += 0x10000
        }

        val table = ArrayList<IndexEntry>()
        for (i in 0 until numRecords) {
            val r = record(indxIndex + 1 + i)
            if (r.ascii(0, 4) != "INDX") corrupt("Invalid INDX record")
            val idxt = r.u32(20).toInt()
            val entries = r.u32(24).toInt()
            for (j in 0 until entries) {
                if (++entryCount > MobiLimits.MAX_INDEX_ENTRIES) tooLarge("Index of over ${MobiLimits.MAX_INDEX_ENTRIES} entries")
                val offset = r.u16(idxt + 4 + 2 * j)
                val nameLength = r.u8(offset)
                val name = r.slice2(offset + 1, offset + 1 + nameLength).decodeToString()
                val startPos = offset + 1 + nameLength
                var controlByteIndex = 0
                var pos = startPos + numControlBytes
                class Tag(val tag: Int, val count: Int?, val bytes: Int?, val numValues: Int)
                val tags = ArrayList<Tag>()
                for (t in tagTable) {
                    val tag = t[0]; val numValues = t[1]; val mask = t[2]; val end = t[3]
                    if (end and 1 != 0) { controlByteIndex++; continue }
                    oneValue()
                    if (mask == 0) corrupt("Bad TAGX mask")
                    val value = r.u8(startPos + controlByteIndex) and mask
                    if (value == mask) {
                        if (mask.countOneBits() > 1) {
                            val (v, l) = varLen(r, pos)
                            tags += Tag(tag, null, v, numValues)
                            pos += l
                        } else tags += Tag(tag, 1, null, numValues)
                    } else tags += Tag(tag, value shr mask.countTrailingZeroBits(), null, numValues)
                }
                val tagMap = HashMap<Int, List<Int>>()
                for (t in tags) {
                    val values = ArrayList<Int>()
                    if (t.count != null) {
                        repeat(t.count * t.numValues) {
                            oneValue()
                            val (v, l) = varLen(r, pos)
                            values += v
                            pos += l
                        }
                    } else {
                        var count = 0
                        while (count < t.bytes!!) {
                            oneValue()
                            val (v, l) = varLen(r, pos)
                            values += v
                            pos += l
                            count += l
                        }
                    }
                    tagMap[t.tag] = values
                }
                table += IndexEntry(name, tagMap)
            }
        }
        return IndexData(table, cncx)
    }

    class NcxItem(val index: Int, val offset: Int?, val label: String, val level: Int?, val pos: List<Int>?, val parent: Int?, val firstChild: Int?) {
        var children: List<NcxItem> = emptyList()
    }

    /** Root items of the book's NCX, children attached; null when it has none. */
    fun ncx(): List<NcxItem>? {
        if (header.indx >= NONE) return null
        val data = index(header.indx.toInt())
        val items = data.table.mapIndexed { i, e ->
            val t = e.tags
            NcxItem(i, t[1]?.firstOrNull(), t[3]?.firstOrNull()?.let { data.cncx[it] } ?: "", t[4]?.firstOrNull(), t[6], t[21]?.firstOrNull(), t[22]?.firstOrNull())
        }
        val byParent = items.groupBy { it.parent }
        for (item in items) if (item.firstChild != null) item.children = byParent[item.index].orEmpty()
        return items.filter { it.level == 0 }
    }
}

internal class Opened(val mobi6: Part?, val kf8: Part?)

private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

// A real picture or font never starts so. Print Replica (AZW4) keeps its pages as a PDF record.
private fun holdsPdf(pdb: Pdb) = (0 until pdb.numRecords).any { i ->
    val from = pdb.from(i)
    pdb.to(i) - from >= 5 && pdb.file.ascii(from, 5) == "%PDF-"
}

private fun refuseFormats(header: Header) {
    if (header.exth?.fixedLayout == "true") throw MobiError(MobiFailure.Unsupported, "Fixed layout")
    // Only in a MOBI6 header: kindlegen fills the field in KF8 books that are no dictionaries (Pro Git).
    val orthographic = header.version < 8 && header.orthographicIndex != 0L && header.orthographicIndex < NONE
    if (orthographic || header.exth?.dictionary == true) throw MobiError(MobiFailure.Unsupported, "Dictionary")
}

/** Checks the file and finds its parts. Throws [MobiError]; never decompresses a protected book. */
internal fun openMobi(file: ByteArray, budget: Budget = Budget()): Opened {
    if (file.size > MobiLimits.MAX_INPUT_BYTES) tooLarge("Input is ${file.size} bytes")
    if (file.startsWith("TPZ".encodeToByteArray())) throw MobiError(MobiFailure.Drm, "Topaz")
    if (file.startsWith(byteArrayOf(0xea.toByte()) + "DRMION".encodeToByteArray() + byteArrayOf(0xee.toByte()))) throw MobiError(MobiFailure.Drm, "KFX DRMION")
    if (MobiFile.isKfx(file)) throw MobiError(MobiFailure.Unsupported, "KFX")
    if (file.size < 78) throw MobiError(MobiFailure.NotMobi, "Too short")
    val magic = file.ascii(60, 8)
    if (magic == "TEXtREAd") throw MobiError(MobiFailure.Unsupported, "PalmDOC TEXtREAd")
    if (magic != "BOOKMOBI") throw MobiError(MobiFailure.NotMobi, "Not a MOBI file")
    val pdb = Pdb(file, budget)
    val first = Header(pdb.record(0))
    // A cut inside the last record leaves no bad offset; only the closing marker shows it. Old makers
    // leave the marker out of books with no pictures: allText checks those by length.
    if (!pdb.closed && first.resourceStart < pdb.numRecords) corrupt("File is cut short: no end-of-file record")
    refuseFormats(first)
    if (holdsPdf(pdb)) throw MobiError(MobiFailure.Unsupported, "Print Replica (AZW4)")
    if (first.version >= 8) return Opened(null, Part(pdb, 0, first, first.resourceStart))
    val mobi6 = Part(pdb, 0, first, first.resourceStart)
    val boundary = first.exth?.boundary ?: NONE
    if (boundary < NONE) {
        val second = try {
            Header(pdb.record(boundary.toInt()))
        } catch (e: MobiError) {
            if (e.failure == MobiFailure.Drm) throw e
            null
        }
        // In a dual file the resources belong to the first part's numbering (as upstream).
        if (second != null) {
            refuseFormats(second)
            return Opened(mobi6, Part(pdb, boundary.toInt(), second, first.resourceStart))
        }
    }
    return Opened(mobi6, null)
}
