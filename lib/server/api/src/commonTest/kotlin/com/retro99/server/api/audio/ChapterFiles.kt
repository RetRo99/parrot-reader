package com.retro99.server.api.audio

/** Small generated audio files with chapters, for the readers' tests: the bytes of real layouts, built here. */
internal object ChapterFiles {
    fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    fun u64(v: Long) = u32(v shr 32) + u32(v and 0xFFFFFFFFL)

    fun box(type: String, vararg parts: ByteArray): ByteArray {
        val payload = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (part in parts) { part.copyInto(payload, at); at += part.size }
        return u32(8L + payload.size) + type.encodeToByteArray() + payload
    }

    val ftyp = box("ftyp", "M4B ".encodeToByteArray(), u32(0), "isom".encodeToByteArray())
    fun mvhd(durationMs: Long) = box("mvhd", u32(0), u32(0), u32(0), u32(1000), u32(durationMs), ByteArray(80))

    /** The Nero list: version, flags, 4 reserved, a count byte, then 100 ns starts and titles. */
    fun chpl(chapters: List<Pair<Long, String>>): ByteArray {
        val entries = chapters.fold(ByteArray(0)) { acc, (ms, title) ->
            val text = title.encodeToByteArray()
            acc + u64(ms * 10_000) + byteArrayOf(text.size.toByte()) + text
        }
        return box("chpl", u32(0), u32(0), byteArrayOf(chapters.size.toByte()), entries)
    }

    fun nero(chapters: List<Pair<Long, String>>, durationMs: Long, moovFirst: Boolean = false): ByteArray {
        val moov = box("moov", mvhd(durationMs), box("udta", chpl(chapters)))
        val mdat = box("mdat", ByteArray(2000))
        return if (moovFirst) ftyp + moov + mdat else ftyp + mdat + moov
    }

    /**
     * A QuickTime chapter track: an audio trak (id 1) whose tref/chap names a text trak (id 2) holding one
     * sample per chapter, in [perChunk] samples per chunk, titles in UTF-8 or UTF-16.
     */
    fun quickTime(
        chapters: List<Pair<Long, String>>,
        durationMs: Long,
        perChunk: Int = 1,
        utf16: Boolean = false,
        wide: Boolean = false,
        stscOverride: ByteArray? = null,
        stszOverride: ByteArray? = null,
        stcoOverride: ByteArray? = null,
        udta: ByteArray = ByteArray(0),
    ): ByteArray {
        val samples = chapters.map { (_, title) ->
            val text = if (utf16) byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + title.flatMap { listOf((it.code shr 8).toByte(), it.code.toByte()) } else title.encodeToByteArray()
            u16(text.size) + text
        }
        val chunks = samples.chunked(perChunk)
        val head = ftyp
        val mdatPayload = chunks.flatMap { chunk -> chunk.map { it.toList() }.flatten() }.toByteArray()
        val mdatStart = head.size + 8L
        val chunkOffsets = ArrayList<Long>()
        var running = mdatStart
        chunks.forEach { chunk -> chunkOffsets += running; running += chunk.sumOf { it.size } }
        val deltas = chapters.indices.map { i -> (chapters.getOrNull(i + 1)?.first ?: durationMs) - chapters[i].first }
        val stts = box("stts", u32(0), u32(deltas.size.toLong()), *deltas.map { u32(1) + u32(it) }.toTypedArray())
        val stszDefault = box("stsz", u32(0), u32(0), u32(samples.size.toLong()), *samples.map { u32(it.size.toLong()) }.toTypedArray())
        val stscDefault = box("stsc", u32(0), u32(1), u32(1) + u32(perChunk.toLong()) + u32(1))
        val stsz = stszOverride ?: stszDefault
        val stsc = stscOverride ?: stscDefault
        val offsetBox = if (wide) box("co64", u32(0), u32(chunkOffsets.size.toLong()), *chunkOffsets.map { u64(it) }.toTypedArray())
        else box("stco", u32(0), u32(chunkOffsets.size.toLong()), *chunkOffsets.map { u32(it) }.toTypedArray())
        val offsetBoxUsed = stcoOverride ?: offsetBox
        val textTrak = box(
            "trak",
            box("tkhd", u32(0), u32(0), u32(0), u32(2), ByteArray(60)),
            box("mdia", box("mdhd", u32(0), u32(0), u32(0), u32(1000), u32(durationMs), u32(0)), box("minf", box("stbl", stts, stsz, stsc, offsetBoxUsed))),
        )
        val audioTrak = box("trak", box("tkhd", u32(0), u32(0), u32(0), u32(1), ByteArray(60)), box("tref", box("chap", u32(2))))
        val moov = box("moov", mvhd(durationMs), audioTrak, textTrak, udta)
        return head + box("mdat", mdatPayload) + moov
    }

    private fun syncsafe(v: Int) = byteArrayOf(((v shr 21) and 0x7F).toByte(), ((v shr 14) and 0x7F).toByte(), ((v shr 7) and 0x7F).toByte(), (v and 0x7F).toByte())

    private fun frame(id: String, body: ByteArray, v4: Boolean, flags: Int = 0) =
        id.encodeToByteArray() + (if (v4) syncsafe(body.size) else u32(body.size.toLong())) + u16(flags) + body

    fun tit2(title: String, v4: Boolean) = frame("TIT2", byteArrayOf(3) + title.encodeToByteArray(), v4)

    fun chap(id: String, startMs: Long, endMs: Long, title: String?, v4: Boolean) =
        frame("CHAP", id.encodeToByteArray() + 0 + u32(startMs) + u32(endMs) + u32(0xFFFFFFFFL) + u32(0xFFFFFFFFL) + (title?.let { tit2(it, v4) } ?: ByteArray(0)), v4)

    fun ctoc(id: String, topLevel: Boolean, children: List<String>, v4: Boolean) =
        frame("CTOC", id.encodeToByteArray() + 0 + byteArrayOf(if (topLevel) 3 else 1, children.size.toByte()) + children.fold(ByteArray(0)) { a, c -> a + c.encodeToByteArray() + 0 }, v4)

    fun id3(frames: List<ByteArray>, v4: Boolean = true, padding: Int = 0, audio: Int = 500): ByteArray {
        val body = frames.fold(ByteArray(0)) { a, b -> a + b } + ByteArray(padding)
        return "ID3".encodeToByteArray() + byteArrayOf(if (v4) 4 else 3, 0, 0) + syncsafe(body.size) + body + ByteArray(audio) { 0x55 }
    }
}
