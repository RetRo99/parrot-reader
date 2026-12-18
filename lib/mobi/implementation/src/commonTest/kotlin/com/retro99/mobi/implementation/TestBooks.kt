package com.retro99.mobi.implementation

/** A big-endian byte writer for making test files. */
internal class W {
    private val b = Bytes()
    val size get() = b.size
    fun u8(v: Int) = apply { b.add(v and 255) }
    fun u16(v: Int) = apply { u8(v ushr 8); u8(v) }
    fun u32(v: Long) = apply { u16((v ushr 16).toInt() and 0xffff); u16((v and 0xffff).toInt()) }
    fun u32(v: Int) = u32(v.toLong() and 0xffffffffL)
    fun bytes(a: ByteArray) = apply { b.add(a) }
    fun text(s: String) = bytes(s.encodeToByteArray())
    fun zeros(n: Int) = apply { repeat(n) { u8(0) } }
    fun to(n: Int) = apply { zeros(n - size) }
    fun array() = b.toByteArray()
}

internal const val NO_INDEX = 0xffffffffL

/** Files in the MOBI format built byte by byte, as the converter's own reading of the format says. */
internal object TestBooks {
    val EOF = byteArrayOf(0xe9.toByte(), 0x8e.toByte(), 13, 10)
    val JPEG = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 1, 2, 3, 4, 5)
    val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)
    val FONT_BYTES = ByteArray(2000) { if (it < 4) byteArrayOf(0, 1, 0, 0)[it] else ('a'.code + it % 7).toByte() }

    fun pdb(records: List<ByteArray>, type: String = "BOOKMOBI", closed: Boolean = true): ByteArray {
        val all = if (type == "BOOKMOBI" && closed) records + listOf(EOF) else records
        val w = W().zeros(60).text(type).zeros(8).u16(all.size)
        var at = 78 + all.size * 8 + 2
        all.forEachIndexed { i, r -> w.u32(at).u32(i * 2); at += r.size }
        w.u16(0)
        val out = w.array().copyOf(at)
        var to = w.size
        for (r in all) { r.copyInto(out, to); to += r.size }
        return out
    }

    fun exth(items: List<Pair<Int, ByteArray>>): ByteArray {
        val body = W()
        items.forEach { (t, d) -> body.u32(t).u32(8 + d.size).bytes(d) }
        return W().text("EXTH").u32(12 + body.size).u32(items.size).bytes(body.array()).array()
    }

    fun record0(
        compression: Int,
        textRecords: Int,
        textLength: Int,
        version: Int,
        title: String = "Test Book",
        encryption: Int = 0,
        resourceStart: Int = 0,
        huffcdic: Int = 0,
        numHuffcdic: Int = 0,
        exth: List<Pair<Int, ByteArray>> = listOf(100 to "A. Writer".encodeToByteArray()),
        indx: Long = NO_INDEX,
        fdst: Int = 0,
        frag: Long = NO_INDEX,
        skel: Long = NO_INDEX,
        orthographic: Long = NO_INDEX,
    ): ByteArray {
        val length = 264
        val exthBytes = exth(exth)
        val titleBytes = title.encodeToByteArray()
        val titleOffset = 16 + length + exthBytes.size
        val w = W().u16(compression).u16(0).u32(textLength).u16(textRecords).u16(4096).u16(encryption).u16(0)
        w.text("MOBI").u32(length).u32(2).u32(65001).u32(0x1234).u32(version).u32(orthographic)
        w.to(84).u32(titleOffset).u32(titleBytes.size).u32(9) // language 9 at byte 95: English
        w.to(108).u32(resourceStart).u32(huffcdic).u32(numHuffcdic)
        w.to(128).u32(0x40)
        w.to(192).u32(fdst).u32(1)
        w.to(240).u32(0).u32(indx).u32(frag).u32(skel)
        w.to(16 + length).bytes(exthBytes).bytes(titleBytes)
        return w.array()
    }

    private fun chunks(text: ByteArray, size: Int = 4096): List<ByteArray> =
        if (text.isEmpty()) listOf(ByteArray(0)) else (text.indices step size).map { text.copyOfRange(it, minOf(it + size, text.size)) }

    /** PalmDOC: copies of earlier text where the last 40 bytes hold it, literals otherwise. */
    fun palmDoc(a: ByteArray): ByteArray {
        val w = W()
        var i = 0
        while (i < a.size) {
            var length = 0
            var distance = 0
            for (d in 1..minOf(i, 40)) {
                var l = 0
                while (l < 10 && i + l < a.size && a[i - d + l] == a[i + l]) l++
                if (l > length) { length = l; distance = d }
            }
            if (length >= 3) {
                val x = 0x8000 or (distance shl 3) or (length - 3)
                w.u16(x)
                i += length
            } else {
                val c = a[i].toInt() and 255
                if (c == 0 || c in 9..0x7f) w.u8(c) else w.u8(1).u8(c)
                i++
            }
        }
        return w.array()
    }

    /** Fixed 14-bit codes in the shape HUFF/CDIC has; a dictionary of bytes and of [words]. */
    fun huffRecords(text: List<ByteArray>, words: List<String>, nested: Boolean = true): Pair<List<ByteArray>, List<ByteArray>> {
        val bits = 14
        val size = 1 shl bits
        val entries = ArrayList<ByteArray>()
        for (i in 0 until 256) entries += byteArrayOf(i.toByte())
        words.forEach { entries += it.encodeToByteArray() }
        while (entries.size < size) entries += "?".encodeToByteArray()
        fun encode(t: ByteArray, literal: Boolean): ByteArray {
            val out = W()
            var buffer = 0L
            var count = 0
            var i = 0
            while (i < t.size) {
                var code = t[i].toInt() and 255
                var used = 1
                if (!literal) for (w in 256 until 256 + words.size) {
                    val e = entries[w]
                    if (e.size > used && i + e.size <= t.size && e.indices.all { t[i + it] == e[it] }) { code = w; used = e.size }
                }
                i += used
                buffer = (buffer shl bits) or (size - 1 - code).toLong()
                count += bits
                while (count >= 8) { count -= 8; out.u8(((buffer ushr count) and 255).toInt()) }
                buffer = buffer and ((1L shl count) - 1)
            }
            if (count > 0) out.u8(((buffer shl (8 - count)) and 255).toInt())
            return out.array()
        }
        val huff = W().text("HUFF").u32(24).u32(24).u32(24 + 1024).u32(0).u32(0)
        repeat(256) { huff.u32(8) }
        for (l in 1..32) huff.u32(if (l < bits) 0xffffffffL else 0L).u32(size - 1)
        val cdics = (0 until size step 1024).map { start ->
            val chunk = entries.subList(start, start + 1024)
            val offsets = W()
            val body = W()
            chunk.forEachIndexed { i, e ->
                offsets.u16(chunk.size * 2 + body.size)
                if (nested && start + i >= 256 && start + i < 256 + words.size) {
                    val v = encode(e, true)
                    body.u16(v.size).bytes(v)
                } else body.u16(0x8000 or e.size).bytes(e)
                if (body.size % 2 != 0) body.u8(0)
            }
            W().text("CDIC").u32(16).u32(size).u32(10).bytes(offsets.array()).bytes(body.array()).array()
        }
        return text.map { encode(it, false) } to listOf(huff.array()) + cdics
    }

    enum class Packing { None, PalmDoc, Huff }

    fun mobi6(html: String, packing: Packing = Packing.PalmDoc, resources: List<ByteArray> = emptyList(), encryption: Int = 0, exth: List<Pair<Int, ByteArray>>? = null): ByteArray {
        val text = chunks(html.encodeToByteArray())
        val (records, extra) = when (packing) {
            Packing.None -> text to emptyList()
            Packing.PalmDoc -> text.map { palmDoc(it) } to emptyList()
            Packing.Huff -> huffRecords(text, listOf("The ", "the ", "<p>", "</p>", "chapter"))
        }
        val resourceStart = 1 + records.size
        val huffAt = resourceStart + resources.size
        val r0 = record0(
            compression = when (packing) { Packing.None -> 1; Packing.PalmDoc -> 2; Packing.Huff -> 17480 },
            textRecords = records.size,
            textLength = html.length,
            version = 6,
            encryption = encryption,
            resourceStart = resourceStart,
            huffcdic = huffAt,
            numHuffcdic = extra.size,
            exth = exth ?: listOf(100 to "A. Writer".encodeToByteArray(), 201 to W().u32(0).array()),
        )
        return pdb(listOf(r0) + records + resources + extra)
    }

    private fun varLen(v: Int): ByteArray {
        var n = v
        val out = ArrayList<Byte>()
        out += (n and 0x7f).toByte()
        n = n ushr 7
        while (n > 0) { out.add(0, (n and 0x7f).toByte()); n = n ushr 7 }
        out[out.size - 1] = (out.last().toInt() or 0x80).toByte()
        return out.toByteArray()
    }

    class Entry(val name: String, val tags: List<Pair<Int, List<Int>>>)

    /** An INDX meta record and one data record. [tagTable]: (tag, values per entry, control mask). */
    private fun index(tagTable: List<Triple<Int, Int, Int>>, entries: List<Entry>, cncx: ByteArray? = null): List<ByteArray> {
        val headerLength = 192
        val tagx = W().text("TAGX").u32(12 + (tagTable.size + 1) * 4).u32(1)
        tagTable.forEach { (t, v, m) -> tagx.u8(t).u8(v).u8(m).u8(0) }
        tagx.u8(0).u8(0).u8(0).u8(1)
        val meta = W().text("INDX").u32(headerLength).to(24).u32(1).u32(65001).to(52).u32(if (cncx != null) 1 else 0).to(headerLength).bytes(tagx.array())
        val body = W()
        val offsets = ArrayList<Int>()
        for (e in entries) {
            offsets += 192 + body.size
            val name = e.name.encodeToByteArray()
            body.u8(name.size).bytes(name)
            var control = 0
            for ((t, _, m) in tagTable) if (e.tags.any { it.first == t }) control = control or (m and -m)
            body.u8(control)
            for ((t, values, _) in tagTable) e.tags.firstOrNull { it.first == t }?.second?.let { list ->
                check(list.size == values)
                list.forEach { body.bytes(varLen(it)) }
            }
        }
        val data = W().text("INDX").to(20).u32(192 + body.size).u32(entries.size).to(192).bytes(body.array())
        data.text("IDXT")
        offsets.forEach { data.u16(it) }
        return listOfNotNull(meta.array(), data.array(), cncx)
    }

    /**
     * A KF8 book. Each chapter is a skeleton with one fragment put into its body. [flows] after
     * the text are found through FDST ("kindle:flow:0001?mime=text/css"). [toc] entries name a
     * chapter by index.
     */
    fun kf8(
        chapters: List<String>,
        flows: List<String> = emptyList(),
        resources: List<ByteArray> = emptyList(),
        toc: List<Pair<String, Int>> = emptyList(),
        title: String = "Test Book",
        exth: List<Pair<Int, ByteArray>> = listOf(100 to "A. Writer".encodeToByteArray()),
        packing: Packing = Packing.None,
        orthographic: Long = NO_INDEX,
    ): ByteArray {
        val text = W()
        val skels = ArrayList<Entry>()
        val frags = ArrayList<Entry>()
        chapters.forEachIndexed { i, body ->
            val open = "<html><head><title>x</title></head><body>"
            val skeleton = (open + "</body></html>").encodeToByteArray()
            val fragment = body.encodeToByteArray()
            val at = text.size
            val insert = at + open.encodeToByteArray().size
            text.bytes(skeleton).bytes(fragment)
            skels += Entry("SKEL" + i.toString().padStart(10, '0'), listOf(1 to listOf(1), 6 to listOf(at, skeleton.size)))
            frags += Entry(insert.toString().padStart(10, '0'), listOf(4 to listOf(i), 6 to listOf(0, fragment.size)))
        }
        val flowRanges = ArrayList<Pair<Int, Int>>()
        flowRanges += 0 to text.size
        for (f in flows) { val s = text.size; text.text(f); flowRanges += s to text.size }
        val all = text.array()
        val records = chunks(all).let { if (packing == Packing.PalmDoc) it.map(::palmDoc) else it }
        val skelIndex = index(listOf(Triple(1, 1, 3), Triple(6, 2, 12)), skels)
        val fragIndex = index(listOf(Triple(4, 1, 1), Triple(6, 2, 12)), frags)
        val cncx = W()
        val labelOffsets = toc.map { (label, _) ->
            val at = cncx.size
            val l = label.encodeToByteArray()
            cncx.bytes(varLen(l.size)).bytes(l)
            at
        }
        val ncxIndex = index(
            listOf(Triple(1, 1, 1), Triple(3, 1, 2), Triple(4, 1, 4), Triple(6, 2, 8)),
            toc.mapIndexed { i, (_, chapter) ->
                Entry(i.toString(), listOf(1 to listOf(0), 3 to listOf(labelOffsets[i]), 4 to listOf(0), 6 to listOf(chapter, 0)))
            },
            cncx.array(),
        )
        val fdst = W().text("FDST").u32(12).u32(flowRanges.size)
        flowRanges.forEach { (a, b) -> fdst.u32(a).u32(b) }
        val resourceStart = 1 + records.size
        val skelAt = resourceStart + resources.size
        val fragAt = skelAt + skelIndex.size
        val ncxAt = fragAt + fragIndex.size
        val fdstAt = ncxAt + (if (toc.isEmpty()) 0 else ncxIndex.size)
        val r0 = record0(
            compression = if (packing == Packing.PalmDoc) 2 else 1,
            textRecords = records.size,
            textLength = all.size,
            version = 8,
            title = title,
            resourceStart = resourceStart,
            exth = exth,
            indx = if (toc.isEmpty()) NO_INDEX else ncxAt.toLong(),
            fdst = fdstAt,
            frag = fragAt.toLong(),
            skel = skelAt.toLong(),
            orthographic = orthographic,
        )
        return pdb(listOf(r0) + records + resources + skelIndex + fragIndex + (if (toc.isEmpty()) emptyList() else ncxIndex) + listOf(fdst.array()))
    }

    fun font(data: ByteArray, zlib: Boolean, xorKey: ByteArray?): ByteArray {
        var body = if (zlib) zlibOf(data) else data
        if (xorKey != null) {
            body = body.copyOf()
            for (i in 0 until minOf(if (xorKey.size == 16) 1024 else 1040, body.size)) body[i] = (body[i].toInt() xor xorKey[i % xorKey.size].toInt()).toByte()
        }
        val flags = (if (zlib) 1 else 0) or (if (xorKey != null) 2 else 0)
        val key = xorKey ?: ByteArray(0)
        return W().text("FONT").u32(data.size).u32(flags).u32(24 + key.size).u32(key.size).u32(24).bytes(key).bytes(body).array()
    }

    fun zlibOf(data: ByteArray): ByteArray {
        val out = Bytes()
        out.add(0x78); out.add(0x9c)
        Deflater(out).deflate(data, 0, data.size)
        var a = 1
        var b = 0
        for (x in data) { a = (a + (x.toInt() and 255)) % 65521; b = (b + a) % 65521 }
        return out.toByteArray() + W().u16(b).u16(a).array()
    }

    /** [file] with the big-endian number [at] bytes after the first [mark] set to [value]. */
    fun patched(file: ByteArray, mark: String, at: Int, value: Long): ByteArray {
        val m = mark.encodeToByteArray()
        val start = (0..file.size - m.size).first { i -> m.indices.all { file[i + it] == m[it] } }
        return file.copyOf().also { W().u32(value).array().copyInto(it, start + at) }
    }

    /** A HUFF book with one CDIC record of [entries] entries, each the same [length]-byte slice. */
    fun sameSliceDictionary(entries: Int, length: Int): ByteArray {
        val bits = entries.countTrailingZeroBits()
        // Empty entries read their zero length from the first offset, which is zero.
        val at = if (length == 0) 0 else entries * 2
        val offsets = W()
        repeat(entries) { offsets.u16(at) }
        val cdic = W().text("CDIC").u32(16).u32(entries).u32(bits).bytes(offsets.array()).u16(0x8000 or length).zeros(length).array()
        val (_, tables) = huffRecords(listOf("x".encodeToByteArray()), emptyList())
        val r0 = record0(17480, 1, 0, 6, resourceStart = 2, huffcdic = 2, numHuffcdic = 2)
        return pdb(listOf(r0, W().u16(((1 shl 14) - 1) shl 2).array(), tables[0], cdic))
    }

    /**
     * A MOBI6 book whose NCX is an index of [entries] entries sharing one offset. The entry has
     * [count] sets of [values] values; [tags] end markers pad the table, [cncxStrings] empty strings
     * come after it.
     */
    fun indexBomb(entries: Int, count: Int = 1, values: Int = 1, tags: Int = 0, cncxStrings: Int = 0): ByteArray {
        val tagx = W().text("TAGX").u32(12 + (tags + 2) * 4).u32(1).u8(1).u8(values).u8(255).u8(0)
        repeat(tags + 1) { tagx.u8(0).u8(0).u8(0).u8(1) }
        val meta = W().text("INDX").u32(192).to(24).u32(1).u32(65001).to(52).u32(if (cncxStrings > 0) 1 else 0).to(192).bytes(tagx.array())
        val body = ByteArray(3 + count * values) { 0x80.toByte() }
        body[0] = 1; body[1] = 'a'.code.toByte(); body[2] = count.toByte()
        val idxt = 192 + body.size
        val data = W().text("INDX").to(20).u32(idxt).u32(entries).to(192).bytes(body).text("IDXT")
        repeat(entries) { data.u16(192) }
        val cncx = ByteArray(cncxStrings) { 0x80.toByte() }
        val text = "<html><body><p>Text</p></body></html>".encodeToByteArray()
        val r0 = record0(1, 1, text.size, 6, resourceStart = 5, indx = 2)
        return pdb(listOf(r0, text, meta.array(), data.array()) + if (cncxStrings > 0) listOf(cncx) else emptyList())
    }

    /** A KF8 book of one skeleton of [size] bytes and [count] empty fragments put into it. */
    fun manyFragments(size: Int, count: Int): ByteArray {
        val open = "<html><head><title>x</title></head><body>"
        val skeleton = (open + "x".repeat(size) + "</body></html>").encodeToByteArray()
        val skels = index(listOf(Triple(1, 1, 3), Triple(6, 2, 12)), listOf(Entry("SKEL", listOf(1 to listOf(count), 6 to listOf(0, skeleton.size)))))
        val frags = index(listOf(Triple(4, 1, 1), Triple(6, 2, 12)), List(count) { Entry(open.length.toString(), listOf(4 to listOf(it), 6 to listOf(0, 0))) })
        val fdst = W().text("FDST").u32(12).u32(1).u32(0).u32(skeleton.size)
        val records = chunks(skeleton)
        val r0 = record0(1, records.size, skeleton.size, 8, resourceStart = 1 + records.size, fdst = 1 + records.size + skels.size + frags.size, frag = 1L + records.size + skels.size, skel = 1L + records.size)
        return pdb(listOf(r0) + records + skels + frags + listOf(fdst.array()))
    }

    /** MOBI6 then KF8 in one file, the first header's EXTH 121 pointing at the second. */
    fun dual(mobi6Html: String, kf8Records: List<ByteArray>): ByteArray {
        val text = chunks(mobi6Html.encodeToByteArray())
        val boundary = 1 + text.size + 1
        val r0 = record0(1, text.size, mobi6Html.length, 6, resourceStart = boundary + kf8Records.size, exth = listOf(121 to W().u32(boundary).array()))
        return pdb(listOf(r0) + text + listOf("BOUNDARY".encodeToByteArray()) + kf8Records)
    }

    /** The records of a file made by [pdb], without its end-of-file record. */
    fun records(file: ByteArray): List<ByteArray> {
        val pdb = Pdb(file)
        return List(pdb.numRecords - 1) { pdb.record(it) }
    }

    val KF8_BODY = "<p id=\"p1\">Chapter text with <b>bold</b>.</p><a href=\"kindle:pos:fid:0001:off:0000000000\">next</a>"
    val CSS = "p { margin: 0 } .big { background: url(kindle:embed:0001?mime=image/jpeg) } @font-face { font-family: x; src: url(kindle:embed:0002?mime=font/ttf) }"
}
