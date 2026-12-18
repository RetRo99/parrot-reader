package com.retro99.server.api.audio

/**
 * Chapters of an MP3 from its ID3v2.3 or v2.4 tag: the `CHAP` frames (id, start and end in milliseconds,
 * a `TIT2` title), narrowed and put in order by the top-level `CTOC` frame when there is one. A tag that
 * cannot be read as expected gives what was read before the fault, or nothing: this never throws. Chapters
 * come in start order; run them through [normalizeChapters] with the file's length.
 */
object Id3Chapters {
    private const val MAX_FRAME_BYTES = 1 shl 20
    private const val MAX_TAG_BYTES = 256L * 1024 * 1024
    private const val MAX_CHAPTERS = 5000
    private const val MAX_TOC_DEPTH = 8

    private class Chap(val id: String, val chapter: AudioChapter)
    private class Toc(val id: String, val topLevel: Boolean, val children: List<String>)

    fun read(source: ByteSource): List<AudioChapter> = try {
        parse(source)
    } catch (_: Exception) {
        emptyList()
    }

    private fun parse(source: ByteSource): List<AudioChapter> {
        val head = source.read(0, 10)
        if (head.size < 10 || head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) return emptyList()
        val major = head[3].toInt()
        if (major != 3 && major != 4) return emptyList()
        val tagFlags = head[5].toInt() and 0xFF
        val tagEnd = minOf(10L + syncsafe(head, 6), source.size, MAX_TAG_BYTES)
        var p = 10L
        if (tagFlags and 0x40 != 0) {
            val extended = source.read(p, 4)
            if (extended.size < 4) return emptyList()
            p += if (major == 4) syncsafe(extended, 0) else 4L + u32(extended, 0)
        }
        val chaps = ArrayList<Chap>()
        val tocs = ArrayList<Toc>()
        while (p + 10 <= tagEnd) {
            val header = source.read(p, 10)
            if (header.size < 10 || header[0].toInt() == 0) break
            val id = ascii(header, 0, 4)
            val size = if (major == 4) syncsafe(header, 4) else u32(header, 4)
            val bodyAt = p + 10
            if (size < 0 || bodyAt + size > tagEnd) break
            if ((id == "CHAP" || id == "CTOC") && size <= MAX_FRAME_BYTES) {
                body(source.read(bodyAt, size.toInt()), major, header[8].toInt(), header[9].toInt(), tagFlags and 0x80 != 0)?.let { body ->
                    if (id == "CHAP") { if (chaps.size < MAX_CHAPTERS) chap(body, major)?.let(chaps::add) } else if (tocs.size < MAX_CHAPTERS) toc(body)?.let(tocs::add)
                }
            }
            p = bodyAt + size
        }
        return inTocOrder(chaps, tocs).sortedBy { it.startMs }
    }

    /** The frame's data with the frame's own flags undone; null for a compressed or encrypted frame, which is not read. */
    private fun body(raw: ByteArray, major: Int, flagsHigh: Int, flagsLow: Int, tagUnsynchronised: Boolean): ByteArray? {
        var data = raw
        var unsynchronised = tagUnsynchronised
        if (major == 4) {
            if (flagsLow and 0x0C != 0) return null
            if (flagsLow and 0x02 != 0) unsynchronised = true
            if (flagsLow and 0x01 != 0) data = data.drop(4).toByteArray()
        } else if (flagsLow and 0xC0 != 0) {
            return null
        }
        return if (unsynchronised) undoUnsynchronisation(data) else data
    }

    private fun undoUnsynchronisation(b: ByteArray): ByteArray {
        val out = ArrayList<Byte>(b.size)
        var i = 0
        while (i < b.size) {
            out += b[i]
            if (b[i] == 0xFF.toByte() && i + 1 < b.size && b[i + 1] == 0.toByte()) i++
            i++
        }
        return out.toByteArray()
    }

    private fun chap(b: ByteArray, major: Int): Chap? {
        val idEnd = b.indexOf(0.toByte())
        if (idEnd < 0 || idEnd + 17 > b.size) return null
        val id = b.decodeToString(0, idEnd)
        val start = u32(b, idEnd + 1)
        val end = u32(b, idEnd + 5).takeIf { it != 0xFFFFFFFFL } ?: start
        return Chap(id, AudioChapter(title(b, idEnd + 17, major), start, end))
    }

    /** The title in the sub-frames after a chapter's fixed fields: TIT2, else TIT3. */
    private fun title(b: ByteArray, from: Int, major: Int): String {
        var p = from
        var subtitle: String? = null
        while (p + 10 <= b.size && b[p].toInt() != 0) {
            val id = ascii(b, p, 4)
            val size = (if (major == 4) syncsafe(b, p + 4) else u32(b, p + 4)).toInt()
            val at = p + 10
            if (size < 0 || at + size > b.size) break
            if (id == "TIT2" && size > 0) return text(b, at, at + size)
            if (id == "TIT3" && size > 0) subtitle = text(b, at, at + size)
            p = at + size
        }
        return subtitle.orEmpty()
    }

    /** A text frame: an encoding byte (0 Latin-1, 1 UTF-16 with a byte order mark, 2 UTF-16BE, 3 UTF-8), then the text. */
    private fun text(b: ByteArray, from: Int, to: Int): String {
        val text = from + 1
        return when (b[from].toInt()) {
            0 -> CharArray(to - text) { (b[text + it].toInt() and 0xFF).toChar() }.concatToString().trimEnd('\u0000')
            1 -> decodeText(b, text, to)
            2 -> decodeUtf16(b, text, to, bigEndian = true)
            else -> b.decodeToString(text, to).trimEnd('\u0000')
        }
    }

    private fun toc(b: ByteArray): Toc? {
        val idEnd = b.indexOf(0.toByte())
        if (idEnd < 0 || idEnd + 3 > b.size) return null
        val flags = b[idEnd + 1].toInt()
        val count = b[idEnd + 2].toInt() and 0xFF
        val children = ArrayList<String>(count)
        var p = idEnd + 3
        repeat(count) {
            val end = (p until b.size).firstOrNull { b[it].toInt() == 0 } ?: return@repeat
            children += b.decodeToString(p, end)
            p = end + 1
        }
        return Toc(b.decodeToString(0, idEnd), topLevel = flags and 0x02 != 0, children)
    }

    /** The chapters the top-level table of contents lists (through nested ones); every chapter when there is none or it lists none. */
    private fun inTocOrder(chaps: List<Chap>, tocs: List<Toc>): List<AudioChapter> {
        val top = tocs.firstOrNull { it.topLevel } ?: return chaps.map { it.chapter }
        val byId = chaps.associateBy { it.id }
        val tocById = tocs.associateBy { it.id }
        val listed = ArrayList<AudioChapter>()
        val seen = HashSet<String>()
        seen += top.id
        // Iterative and shallow: a table of contents is untrusted, and a long chain of nested ones must not overflow the stack.
        val stack = ArrayList<Iterator<String>>().apply { add(top.children.iterator()) }
        while (stack.isNotEmpty()) {
            val children = stack.last()
            if (!children.hasNext()) { stack.removeAt(stack.lastIndex); continue }
            val child = children.next()
            if (!seen.add(child)) continue
            val chapter = byId[child]
            val nested = tocById[child]
            if (chapter != null) listed += chapter.chapter else if (nested != null && stack.size < MAX_TOC_DEPTH) stack.add(nested.children.iterator())
        }
        return listed.ifEmpty { chaps.map { it.chapter } }
    }

    private fun ascii(b: ByteArray, at: Int, n: Int) = CharArray(n) { (b[at + it].toInt() and 0xFF).toChar() }.concatToString()
    private fun syncsafe(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0x7F) shl 21) or ((b[at + 1].toLong() and 0x7F) shl 14) or
            ((b[at + 2].toLong() and 0x7F) shl 7) or (b[at + 3].toLong() and 0x7F)
    private fun u32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)
}

/** The chapters inside one audio file, by what the file is: MP4 family (`ftyp`) or MP3 (`ID3`). */
object EmbeddedChapters {
    fun read(source: ByteSource): List<AudioChapter> {
        val head = try { source.read(0, 12) } catch (_: Exception) { return emptyList() }
        return when {
            head.size >= 8 && CharArray(4) { (head[4 + it].toInt() and 0xFF).toChar() }.concatToString() == "ftyp" -> Mp4Chapters.read(source)
            head.size >= 3 && head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() -> Id3Chapters.read(source)
            else -> emptyList()
        }
    }
}
