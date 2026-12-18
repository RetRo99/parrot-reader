package com.retro99.books.data.audio

/** What an audio file says about itself. Every field is null when the file does not say it. */
data class AudioTags(
    val title: String? = null,
    val album: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val narrator: String? = null,
    val composer: String? = null,
    /** "3/12" or "3 of 12": the 3 and the 12. */
    val track: Int? = null,
    val trackTotal: Int? = null,
    val disc: Int? = null,
    val series: String? = null,
    val seriesPart: String? = null,
    /** Embedded cover art as stored (JPEG or PNG). */
    val cover: ByteArray? = null,
) {
    /** [narrator], else the composer: Audible and Audiobookshelf both put the reader there. */
    val narratorOrComposer: String? get() = narrator ?: composer
}

/** Random reads from a file that may be far larger than memory. [read] returns fewer bytes at the end. */
interface RangeSource {
    val size: Long
    suspend fun read(offset: Long, length: Int): ByteArray
}

private const val MAX_TAG_BYTES = 32 * 1024 * 1024
private const val OGG_SCAN_BYTES = 128 * 1024

/** A cover bigger than this is left out; the rest of the tags are kept. */
private const val MAX_COVER_BYTES = 10 * 1024 * 1024

/** Boxes, blocks and entries read from one file: a hostile file cannot keep the reader busy longer. */
private const val MAX_STRUCTURES = 10_000

/**
 * The tags of an audio file, read from its content, never its name: ID3v2 (mp3, and any file that starts
 * with one), MP4 `ilst` (m4a, m4b, mp4, aac in MP4), FLAC and Ogg or Opus comments. A file with no tags, a
 * format without them (wav, aiff) or a damaged tag gives empty [AudioTags]; it never throws.
 */
suspend fun readAudioTags(source: RangeSource): AudioTags = try {
    val head = source.read(0, 12)
    when {
        head.startsWith("ID3") -> readId3(source, head)
        head.size >= 8 && head.ascii(4, 4) == "ftyp" -> readMp4(source)
        head.startsWith("fLaC") -> readFlac(source)
        head.startsWith("OggS") -> readOgg(source)
        else -> AudioTags()
    }
} catch (_: Exception) {
    AudioTags()
}

internal class TagBuilder {
    var title: String? = null
    var album: String? = null
    var artist: String? = null
    var albumArtist: String? = null
    var narrator: String? = null
    var composer: String? = null
    var track: Int? = null
    var trackTotal: Int? = null
    var disc: Int? = null
    var series: String? = null
    var seriesPart: String? = null
    var cover: ByteArray? = null

    /** A named text field of the Vorbis and ID3 "user text" kind (SERIES, NARRATOR...). */
    fun custom(key: String, value: String) {
        val text = value.trim()
        if (text.isEmpty()) return
        when (key.uppercase().replace('_', ' ').replace('-', ' ').trim()) {
            "NARRATOR", "NARRATED BY", "READER", "READ BY" -> narrator = narrator ?: text
            "SERIES", "SERIES NAME", "MOVEMENTNAME" -> series = series ?: text
            "SERIES PART", "SERIES INDEX", "SERIES NUMBER", "SERIESPART", "MOVEMENT", "MOVEMENT INDEX" ->
                seriesPart = seriesPart ?: text
        }
    }

    fun trackText(text: String) = numberPair(text).let { (n, total) -> track = track ?: n; trackTotal = trackTotal ?: total }
    fun discText(text: String) = numberPair(text).let { (n, _) -> disc = disc ?: n }

    fun build() = AudioTags(
        title = title.clean(), album = album.clean(), artist = artist.clean(), albumArtist = albumArtist.clean(),
        narrator = narrator.clean(), composer = composer.clean(), track = track, trackTotal = trackTotal, disc = disc,
        series = series.clean(), seriesPart = seriesPart.clean(), cover = cover?.takeIf { it.isNotEmpty() },
    )

    private fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }
}

/** The first two runs of digits of "3/12", "3 of 12" or "03": (3, 12), (3, null). */
internal fun numberPair(text: String): Pair<Int?, Int?> {
    val runs = Regex("\\d+").findAll(text).map { it.value.toIntOrNull() }.toList()
    return runs.getOrNull(0) to runs.getOrNull(1)
}

internal fun ByteArray.startsWith(text: String) = size >= text.length && ascii(0, text.length) == text

internal fun ByteArray.ascii(offset: Int, length: Int): String =
    if (offset < 0 || offset + length > size) "" else buildString { for (i in offset until offset + length) append((this@ascii[i].toInt() and 0xFF).toChar()) }

internal fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
internal fun ByteArray.be16(at: Int) = (u8(at) shl 8) or u8(at + 1)
internal fun ByteArray.be32(at: Int): Long =
    (u8(at).toLong() shl 24) or (u8(at + 1).toLong() shl 16) or (u8(at + 2).toLong() shl 8) or u8(at + 3).toLong()
internal fun ByteArray.le32(at: Int): Long =
    (u8(at + 3).toLong() shl 24) or (u8(at + 2).toLong() shl 16) or (u8(at + 1).toLong() shl 8) or u8(at).toLong()
internal fun ByteArray.be64(at: Int): Long = (be32(at) shl 32) or be32(at + 4)

private fun ByteArray.synchsafe(at: Int) =
    (u8(at) shl 21) or (u8(at + 1) shl 14) or (u8(at + 2) shl 7) or u8(at + 3)

// ---- ID3v2 ----

private suspend fun readId3(source: RangeSource, head: ByteArray): AudioTags {
    val version = head.u8(3)
    if (version !in 2..4) return AudioTags()
    val flags = head.u8(5)
    val tagSize = source.read(0, 10).synchsafe(6)
    var body = source.read(10, minOf(tagSize, MAX_TAG_BYTES))
    // Whole-tag unsynchronisation of v2.2 and v2.3; v2.4 marks each frame instead.
    if (version < 4 && flags and 0x80 != 0) body = deUnsync(body)
    val builder = TagBuilder()
    var pos = 0
    if (version >= 3 && flags and 0x40 != 0) {
        if (body.size < 4) return AudioTags()
        val skip = if (version == 4) body.synchsafe(0).toLong() else body.be32(0) + 4
        if (skip < 6 || skip > body.size) return AudioTags()
        pos = skip.toInt()
    }
    val idLength = if (version == 2) 3 else 4
    val headerLength = if (version == 2) 6 else 10
    while (pos + headerLength <= body.size && body.u8(pos) != 0) {
        val id = body.ascii(pos, idLength)
        val size: Long = when (version) {
            2 -> ((body.u8(pos + 3) shl 16) or (body.u8(pos + 4) shl 8) or body.u8(pos + 5)).toLong()
            3 -> body.be32(pos + 4)
            else -> body.synchsafe(pos + 4).toLong()
        }
        val start = pos + headerLength
        if (size < 0 || start + size > body.size) break
        val end = start + size.toInt()
        val frameFlags = if (version >= 3) body.u8(pos + 9) else 0
        val data = frameData(body.copyOfRange(start, end), version, frameFlags)
        if (data != null) id3Frame(builder, id, data)
        pos = end
    }
    return builder.build()
}

/** The frame's bytes as the text reader wants them, or null for a frame it cannot read (compressed, encrypted). */
private fun frameData(raw: ByteArray, version: Int, flags: Int): ByteArray? {
    var data = raw
    if (version == 3) {
        if (flags and 0xC0 != 0) return null
        if (flags and 0x20 != 0) data = data.copyOfRange(minOf(1, data.size), data.size)
    } else if (version == 4) {
        if (flags and 0x0C != 0) return null
        if (flags and 0x40 != 0) data = data.copyOfRange(minOf(1, data.size), data.size)
        if (flags and 0x01 != 0) data = data.copyOfRange(minOf(4, data.size), data.size)
        if (flags and 0x02 != 0) data = deUnsync(data)
    }
    return data
}

/** Undoes unsynchronisation: every 0xFF 0x00 was an 0xFF. */
private fun deUnsync(bytes: ByteArray): ByteArray {
    val out = ByteArray(bytes.size)
    var n = 0
    var i = 0
    while (i < bytes.size) {
        out[n++] = bytes[i]
        if (bytes[i] == 0xFF.toByte() && i + 1 < bytes.size && bytes[i + 1].toInt() == 0) i++
        i++
    }
    return out.copyOf(n)
}

private fun id3Frame(b: TagBuilder, id: String, data: ByteArray) {
    if (data.isEmpty()) return
    when (id) {
        "APIC", "PIC" -> if (b.cover == null) b.cover = id3Picture(data, id == "PIC")
        "TXXX", "TXX" -> {
            val encoding = data.u8(0)
            val (description, next) = id3String(data, 1, encoding)
            b.custom(description, id3Text(data, next, encoding))
        }
        else -> {
            if (!id.startsWith("T")) return
            val text = id3Text(data, 1, data.u8(0))
            when (id) {
                "TIT2", "TT2" -> b.title = b.title ?: text
                "TALB", "TAL" -> b.album = b.album ?: text
                "TPE1", "TP1" -> b.artist = b.artist ?: text
                "TPE2", "TP2" -> b.albumArtist = b.albumArtist ?: text
                "TCOM", "TCM" -> b.composer = b.composer ?: text
                "TRCK", "TRK" -> b.trackText(text)
                "TPOS", "TPA" -> b.discText(text)
                "MVNM" -> b.custom("SERIES", text)
                "MVIN" -> b.custom("SERIES PART", text)
            }
        }
    }
}

/** A text frame's text from [from]; several values (separated by a null) are joined with ", ". */
private fun id3Text(data: ByteArray, from: Int, encoding: Int): String {
    if (from >= data.size) return ""
    return decodeId3(data.copyOfRange(from, data.size), encoding).split('\u0000').map { it.trim() }.filter { it.isNotEmpty() }
        .joinToString(", ")
}

/** The null-terminated string at [from] and where the next field starts. */
private fun id3String(data: ByteArray, from: Int, encoding: Int): Pair<String, Int> {
    val wide = encoding == 1 || encoding == 2
    var end = from
    while (end < data.size) {
        if (wide) {
            if (end + 1 >= data.size || (data[end].toInt() == 0 && data[end + 1].toInt() == 0)) break
            end += 2
        } else {
            if (data[end].toInt() == 0) break
            end += 1
        }
    }
    val text = decodeId3(data.copyOfRange(from, minOf(end, data.size)), encoding)
    return text to minOf(end + if (wide) 2 else 1, data.size)
}

private fun id3Picture(data: ByteArray, v22: Boolean): ByteArray? {
    val encoding = data.u8(0)
    var pos = 1
    if (v22) pos += 3 else {
        while (pos < data.size && data[pos].toInt() != 0) pos++
        pos++
    }
    pos++ // picture type
    if (pos >= data.size) return null
    pos = id3String(data, pos, encoding).second
    return data.copyOfRange(pos, data.size).takeIf { it.size in 5..MAX_COVER_BYTES }
}

private fun decodeId3(bytes: ByteArray, encoding: Int): String = when (encoding) {
    0 -> buildString { for (b in bytes) append((b.toInt() and 0xFF).toChar()) }
    1 -> {
        val littleEndian = !(bytes.size >= 2 && bytes.u8(0) == 0xFE && bytes.u8(1) == 0xFF)
        val skip = if (bytes.size >= 2 && ((bytes.u8(0) == 0xFF && bytes.u8(1) == 0xFE) || (bytes.u8(0) == 0xFE && bytes.u8(1) == 0xFF))) 2 else 0
        utf16(bytes, skip, littleEndian)
    }
    2 -> utf16(bytes, 0, false)
    else -> bytes.decodeToString()
}

private fun utf16(bytes: ByteArray, from: Int, littleEndian: Boolean): String = buildString {
    var i = from
    while (i + 1 < bytes.size) {
        val unit = if (littleEndian) bytes.u8(i) or (bytes.u8(i + 1) shl 8) else (bytes.u8(i) shl 8) or bytes.u8(i + 1)
        append(unit.toChar())
        i += 2
    }
}

// ---- MP4 ----

private suspend fun readMp4(source: RangeSource): AudioTags {
    var offset = 0L
    var boxes = 0
    while (offset + 8 <= source.size && boxes++ < MAX_STRUCTURES) {
        val header = source.read(offset, 16)
        if (header.size < 8) break
        var size = header.be32(0)
        val type = header.ascii(4, 4)
        var headerSize = 8
        if (size == 1L && header.size >= 16) { size = header.be64(8); headerSize = 16 }
        if (size == 0L) size = source.size - offset
        // A box that ends before its own header does, or past the end of the file, is damage or a trap.
        if (size < headerSize || size > source.size - offset) break
        if (type == "moov") {
            val bodySize = size - headerSize
            if (bodySize > MAX_TAG_BYTES) return AudioTags()
            val moov = source.read(offset + headerSize, bodySize.toInt())
            return mp4Tags(moov)
        }
        offset += size
    }
    return AudioTags()
}

private fun ByteArray.children(from: Int, to: Int): List<Triple<String, Int, Int>> {
    val out = mutableListOf<Triple<String, Int, Int>>()
    var pos = from
    while (pos + 8 <= to && out.size < MAX_STRUCTURES) {
        val size = be32(pos)
        if (size < 8 || pos + size > to) break
        val next = pos + size.toInt()
        out += Triple(ascii(pos + 4, 4), pos + 8, next)
        pos = next
    }
    return out
}

private fun mp4Tags(moov: ByteArray): AudioTags {
    val udta = moov.children(0, moov.size).firstOrNull { it.first == "udta" } ?: return AudioTags()
    val meta = moov.children(udta.second, udta.third).firstOrNull { it.first == "meta" } ?: return AudioTags()
    val ilst = moov.children(meta.second + 4, meta.third).firstOrNull { it.first == "ilst" } ?: return AudioTags()
    val b = TagBuilder()
    for ((key, start, end) in moov.children(ilst.second, ilst.third)) {
        val parts = moov.children(start, end)
        val data = parts.firstOrNull { it.first == "data" } ?: continue
        if (data.third - data.second < 8) continue
        val type = moov.u8(data.second + 3)
        val payload = moov.copyOfRange(data.second + 8, data.third)
        val text = if (type == 1) payload.decodeToString() else ""
        when (key) {
            "©nam" -> b.title = b.title ?: text
            "©alb" -> b.album = b.album ?: text
            "©ART" -> b.artist = b.artist ?: text
            "aART" -> b.albumArtist = b.albumArtist ?: text
            "©wrt" -> b.composer = b.composer ?: text
            "©nrt" -> b.narrator = b.narrator ?: text
            "©mvn" -> b.custom("SERIES", text)
            "©mvi" -> b.custom("SERIES PART", if (type == 1) text else payload.bigEndianInt().toString())
            "trkn" -> if (payload.size >= 6) { b.track = b.track ?: payload.be16(2); b.trackTotal = b.trackTotal ?: payload.be16(4).takeIf { it > 0 } }
            "disk" -> if (payload.size >= 4) b.disc = b.disc ?: payload.be16(2)
            "covr" -> if (b.cover == null && payload.size <= MAX_COVER_BYTES) b.cover = payload
            "----" -> {
                val name = parts.firstOrNull { it.first == "name" }?.let { moov.ascii(it.second + 4, it.third - it.second - 4) }
                if (name != null) b.custom(name, text)
            }
        }
    }
    return b.build()
}

private fun ByteArray.bigEndianInt(): Int = fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 0xFF) }

// ---- FLAC and Ogg ----

private suspend fun readFlac(source: RangeSource): AudioTags {
    val b = TagBuilder()
    var offset = 4L
    var blocks = 0
    while (offset + 4 <= source.size && blocks++ < MAX_STRUCTURES) {
        val header = source.read(offset, 4)
        if (header.size < 4) break
        val last = header.u8(0) and 0x80 != 0
        val type = header.u8(0) and 0x7F
        val length = (header.u8(1) shl 16) or (header.u8(2) shl 8) or header.u8(3)
        if (length > MAX_TAG_BYTES) break
        when (type) {
            4 -> vorbisComments(b, source.read(offset + 4, length), 0)
            6 -> if (b.cover == null && length <= MAX_COVER_BYTES + 1024) b.cover = flacPicture(source.read(offset + 4, length))
        }
        if (last) break
        offset += 4 + length
    }
    return b.build()
}

private fun flacPicture(block: ByteArray): ByteArray? {
    if (block.size < 32) return null
    var pos = 4
    pos += 4 + block.be32(pos).toInt() // mime
    if (pos < 0 || pos + 4 > block.size) return null
    pos += 4 + block.be32(pos).toInt() // description
    pos += 16 // width, height, depth, colours
    if (pos < 0 || pos + 4 > block.size) return null
    val length = block.be32(pos).toInt()
    pos += 4
    return if (length in 1..MAX_COVER_BYTES && pos + length <= block.size) block.copyOfRange(pos, pos + length) else null
}

private suspend fun readOgg(source: RangeSource): AudioTags {
    val head = source.read(0, OGG_SCAN_BYTES)
    val b = TagBuilder()
    val opus = head.indexOfAscii("OpusTags")
    val vorbis = head.indexOfAscii("\u0003vorbis")
    when {
        opus >= 0 -> vorbisComments(b, head, opus + 8)
        vorbis >= 0 -> vorbisComments(b, head, vorbis + 7)
    }
    return b.build()
}

private fun ByteArray.indexOfAscii(text: String): Int {
    for (i in 0..size - text.length) if (ascii(i, text.length) == text) return i
    return -1
}

/** Vorbis comments at [from]: little-endian lengths, "KEY=value" entries. A cut-off list keeps what came before. */
private fun vorbisComments(b: TagBuilder, data: ByteArray, from: Int) {
    var pos = from.toLong()
    if (pos + 4 > data.size) return
    pos += 4 + data.le32(pos.toInt()) // vendor
    if (pos + 4 > data.size) return
    val count = data.le32(pos.toInt())
    pos += 4
    var read = 0L
    while (read++ < count && read <= MAX_STRUCTURES) {
        if (pos + 4 > data.size) return
        val length = data.le32(pos.toInt())
        pos += 4
        if (pos + length > data.size) return
        val entry = data.copyOfRange(pos.toInt(), (pos + length).toInt()).decodeToString()
        pos += length
        val eq = entry.indexOf('=')
        if (eq <= 0) continue
        val value = entry.substring(eq + 1)
        when (val key = entry.substring(0, eq).uppercase()) {
            "TITLE" -> b.title = b.title ?: value
            "ALBUM" -> b.album = b.album ?: value
            "ARTIST" -> b.artist = b.artist ?: value
            "ALBUMARTIST" -> b.albumArtist = b.albumArtist ?: value
            "COMPOSER" -> b.composer = b.composer ?: value
            "TRACKNUMBER" -> b.trackText(value)
            "TRACKTOTAL", "TOTALTRACKS" -> b.trackTotal = b.trackTotal ?: value.trim().toIntOrNull()
            "DISCNUMBER" -> b.discText(value)
            else -> b.custom(key, value)
        }
    }
}
