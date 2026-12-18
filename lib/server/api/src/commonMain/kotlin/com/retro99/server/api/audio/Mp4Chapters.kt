package com.retro99.server.api.audio

/**
 * Chapters of an MP4, M4B or M4A file, read from its bytes: the Nero `chpl` atom (moov/udta/chpl), else the
 * QuickTime chapter track (a text track the audio track points at with `tref/chap`). Any file that cannot be
 * read as expected gives no chapters: this never throws. Chapters come in start order with each end the next
 * start; run them through [normalizeChapters] with the file's length.
 */
object Mp4Chapters {
    private const val MAX_MOOV_BYTES = 64L * 1024 * 1024
    private const val MAX_SAMPLES = 200_000
    private const val MAX_TOP_LEVEL_BOXES = 100_000
    private const val NERO_MAX = 255

    fun read(source: ByteSource): List<AudioChapter> = read(source, useNero = true)

    /** [useNero] false reads only the QuickTime chapter track (for files that have both, which tests want to tell apart). */
    internal fun read(source: ByteSource, useNero: Boolean): List<AudioChapter> = try {
        val moov = findMoov(source)?.takeIf { it.size in 8..MAX_MOOV_BYTES }
        if (moov == null) {
            emptyList()
        } else {
            val bytes = source.read(moov.start, moov.size.toInt())
            val root = Box("moov", 0, bytes.size)
            val movieMs = child(bytes, root, "mvhd")?.let { movieDurationMs(bytes, it) }
            val listed = if (useNero) nero(bytes, root, movieMs) else emptyList()
            // chpl counts in one byte: a full list may be a cut one, so the track, which has no such limit, is read too.
            if (listed.isNotEmpty() && listed.size < NERO_MAX) {
                listed
            } else {
                quickTime(bytes, root, source, movieMs).let { track -> if (track.size > listed.size) track else listed }
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private class Range(val start: Long, val size: Long)

    /** A box's content: [start, end) in the buffer. */
    private class Box(val type: String, val start: Int, val end: Int)

    private fun findMoov(source: ByteSource): Range? {
        var offset = 0L
        repeat(MAX_TOP_LEVEL_BOXES) {
            if (offset + 8 > source.size) return null
            val header = source.read(offset, 16)
            if (header.size < 8) return null
            var size = u32(header, 0)
            var headerSize = 8
            if (size == 1L) {
                if (header.size < 16) return null
                size = u64(header, 8)
                headerSize = 16
            } else if (size == 0L) {
                size = source.size - offset
            }
            if (size < headerSize) return null
            if (type(header, 4) == "moov") return Range(offset + headerSize, minOf(size, source.size - offset) - headerSize)
            offset += size
        }
        return null
    }

    private fun boxes(b: ByteArray, from: Int, to: Int): List<Box> {
        val list = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = u32(b, p)
            var header = 8
            if (size == 1L) {
                if (p + 16 > to) break
                size = u64(b, p + 8)
                header = 16
            } else if (size == 0L) {
                size = (to - p).toLong()
            }
            if (size < header) break
            val end = minOf(p.toLong() + size, to.toLong()).toInt()
            list += Box(type(b, p + 4), p + header, end)
            p = end
        }
        return list
    }

    private fun children(b: ByteArray, box: Box, type: String) = boxes(b, box.start, box.end).filter { it.type == type }
    private fun child(b: ByteArray, box: Box, type: String) = children(b, box, type).firstOrNull()
    private fun path(b: ByteArray, box: Box, vararg types: String): Box? = types.fold(box as Box?) { at, type -> at?.let { child(b, it, type) } }

    private fun movieDurationMs(b: ByteArray, mvhd: Box): Long? = timescaleAndDuration(b, mvhd)?.let { (scale, duration) -> duration * 1000 / scale }

    /** mvhd and mdhd share a layout: version, flags, two dates, the timescale, the duration. */
    private fun timescaleAndDuration(b: ByteArray, box: Box): Pair<Long, Long>? {
        val version = b.getOrNull(box.start)?.toInt() ?: return null
        val dates = if (version == 1) 16 else 8
        val at = box.start + 4 + dates
        if (at + (if (version == 1) 12 else 8) > box.end) return null
        val scale = u32(b, at).takeIf { it > 0 } ?: return null
        val duration = if (version == 1) u64(b, at + 4) else u32(b, at + 4)
        return scale to duration
    }

    /** Nero's list: version, flags, 4 reserved bytes, a one-byte count, then per chapter a start in 100 ns units and a length-prefixed title. */
    private fun nero(b: ByteArray, moov: Box, movieMs: Long?): List<AudioChapter> {
        val chpl = path(b, moov, "udta", "chpl") ?: return emptyList()
        var p = chpl.start + 8
        if (p >= chpl.end) return emptyList()
        val count = b[p++].toInt() and 0xFF
        val starts = ArrayList<Pair<Long, String>>()
        repeat(count) {
            if (p + 9 > chpl.end) return@repeat
            val start = u64(b, p) / 10_000
            val length = b[p + 8].toInt() and 0xFF
            p += 9
            val titleEnd = minOf(p + length, chpl.end)
            starts += start to b.decodeToString(p, titleEnd)
            p = titleEnd
        }
        return withEnds(starts, movieMs)
    }

    private fun withEnds(starts: List<Pair<Long, String>>, lastEndMs: Long?): List<AudioChapter> =
        starts.mapIndexed { index, (start, title) ->
            AudioChapter(title, start, starts.getOrNull(index + 1)?.first ?: lastEndMs ?: start)
        }.sortedBy { it.startMs }

    private fun quickTime(b: ByteArray, moov: Box, source: ByteSource, movieMs: Long?): List<AudioChapter> {
        val traks = children(b, moov, "trak")
        val chapterTrackId = traks.firstNotNullOfOrNull { trak ->
            path(b, trak, "tref", "chap")?.takeIf { it.end - it.start >= 4 }?.let { u32(b, it.start) }
        } ?: return emptyList()
        val trak = traks.firstOrNull { trackId(b, it) == chapterTrackId } ?: return emptyList()
        val mdia = child(b, trak, "mdia") ?: return emptyList()
        val scale = child(b, mdia, "mdhd")?.let { timescaleAndDuration(b, it) }?.first ?: return emptyList()
        val stbl = path(b, mdia, "minf", "stbl") ?: return emptyList()
        val sizes = sampleSizes(b, child(b, stbl, "stsz") ?: return emptyList())
        val times = sampleStarts(b, child(b, stbl, "stts") ?: return emptyList(), sizes.size)
        val offsets = sampleOffsets(b, stbl, sizes)
        val count = minOf(sizes.size, times.size, offsets.size)
        val starts = ArrayList<Pair<Long, String>>(count)
        for (i in 0 until count) {
            val sample = source.read(offsets[i], sizes[i].coerceAtMost(MAX_SAMPLE_BYTES))
            starts += (times[i] * 1000 / scale) to sampleText(sample)
        }
        return withEnds(starts, movieMs)
    }

    private const val MAX_SAMPLE_BYTES = 4096

    private fun trackId(b: ByteArray, trak: Box): Long? {
        val tkhd = child(b, trak, "tkhd") ?: return null
        val version = b.getOrNull(tkhd.start)?.toInt() ?: return null
        val at = tkhd.start + 4 + if (version == 1) 16 else 8
        return if (at + 4 <= tkhd.end) u32(b, at) else null
    }

    /** Each sample's size; empty when the table cannot be believed (a size of 2 GB or more, a count the box is too short for). */
    private fun sampleSizes(b: ByteArray, stsz: Box): List<Int> {
        val fixed = u32(b, stsz.start + 4)
        val declared = u32(b, stsz.start + 8)
        if (fixed > Int.MAX_VALUE || declared > MAX_SAMPLES) return emptyList()
        val count = declared.toInt()
        if (fixed == 0L && stsz.start + 12 + count * 4L > stsz.end) return emptyList()
        return List(count) { i ->
            if (fixed != 0L) fixed.toInt() else u32(b, stsz.start + 12 + i * 4).also { if (it > Int.MAX_VALUE) return emptyList() }.toInt()
        }
    }

    /** Each sample's start in the track's timescale, from the (count, delta) runs. */
    private fun sampleStarts(b: ByteArray, stts: Box, samples: Int): List<Long> {
        val runs = u32(b, stts.start + 4).toInt()
        val starts = ArrayList<Long>(samples)
        var time = 0L
        var at = stts.start + 8
        var run = 0
        while (run < runs && at + 8 <= stts.end && starts.size < samples) {
            val n = u32(b, at)
            val delta = u32(b, at + 4)
            var i = 0L
            while (i < n && starts.size < samples) {
                starts += time
                time += delta
                i++
            }
            at += 8
            run++
        }
        return starts
    }

    /** Each sample's file offset: chunks from stco or co64, filled by the stsc runs of samples per chunk. */
    private fun sampleOffsets(b: ByteArray, stbl: Box, sizes: List<Int>): List<Long> {
        val stco = child(b, stbl, "stco")
        val co64 = child(b, stbl, "co64")
        val wide = stco == null
        val table = stco ?: co64 ?: return emptyList()
        val stsc = child(b, stbl, "stsc") ?: return emptyList()
        val chunkCount = minOf(u32(b, table.start + 4), MAX_SAMPLES.toLong()).toInt()
        val runCount = u32(b, stsc.start + 4).toInt()
        val result = ArrayList<Long>(sizes.size)
        var sample = 0
        var run = 0
        var perChunk = 0
        for (chunk in 1..chunkCount) {
            val chunkAt = table.start + 8 + (chunk - 1) * if (wide) 8 else 4
            if (chunkAt + (if (wide) 8 else 4) > table.end) break
            var offset = if (wide) u64(b, chunkAt) else u32(b, chunkAt)
            // The runs are in chunk order: step on to the last one that has started, never back over them.
            while (run < runCount) {
                val at = stsc.start + 8 + run * 12
                if (at + 12 > stsc.end || u32(b, at) > chunk) break
                perChunk = u32(b, at + 4).coerceAtMost(MAX_SAMPLES.toLong()).toInt()
                run++
            }
            repeat(perChunk) {
                if (sample >= sizes.size) return result
                result += offset
                offset += sizes[sample++]
            }
        }
        return result
    }

    /** A text sample: a 16-bit length, then the text in UTF-8, or UTF-16 after a byte order mark. */
    private fun sampleText(sample: ByteArray): String {
        if (sample.size < 2) return ""
        val length = minOf(((sample[0].toInt() and 0xFF) shl 8) or (sample[1].toInt() and 0xFF), sample.size - 2)
        return decodeText(sample, 2, 2 + length)
    }

    private fun type(b: ByteArray, at: Int) = CharArray(4) { (b[at + it].toInt() and 0xFF).toChar() }.concatToString()
    private fun u32(b: ByteArray, at: Int): Long {
        if (at < 0 || at + 4 > b.size) throw IndexOutOfBoundsException()
        return ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)
    }
    private fun u64(b: ByteArray, at: Int): Long = (u32(b, at) shl 32) or u32(b, at + 4)
}

/** Text in a tag or sample: UTF-16 after a byte order mark, else UTF-8; a trailing zero is dropped. */
internal fun decodeText(b: ByteArray, from: Int, to: Int): String {
    if (to - from >= 2) {
        val first = b[from].toInt() and 0xFF
        val second = b[from + 1].toInt() and 0xFF
        val bigEndian = first == 0xFE && second == 0xFF
        if (bigEndian || (first == 0xFF && second == 0xFE)) return decodeUtf16(b, from + 2, to, bigEndian)
    }
    return b.decodeToString(from, to).trimEnd('\u0000')
}

internal fun decodeUtf16(b: ByteArray, from: Int, to: Int, bigEndian: Boolean): String {
    val chars = CharArray((to - from) / 2) { i ->
        val high = b[from + i * 2 + if (bigEndian) 0 else 1].toInt() and 0xFF
        val low = b[from + i * 2 + if (bigEndian) 1 else 0].toInt() and 0xFF
        ((high shl 8) or low).toChar()
    }
    return chars.concatToString().trimEnd('\u0000')
}
