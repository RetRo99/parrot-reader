package com.retro99.books.data.audio

/** Bytes of the tag formats the reader knows, built by hand so no binary fixture is checked in. */
internal class BytesSource(private val bytes: ByteArray) : RangeSource {
    override val size: Long = bytes.size.toLong()
    override suspend fun read(offset: Long, length: Int): ByteArray =
        if (offset >= bytes.size) byteArrayOf() else bytes.copyOfRange(offset.toInt(), minOf(bytes.size.toLong(), offset + length).toInt())
}

private fun String.latin1() = ByteArray(length) { this[it].code.toByte() }
private fun int32(value: Int) = byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
private fun le32(value: Int) = int32(value).reversedArray()
private fun synchsafe(value: Int) = byteArrayOf((value shr 21 and 0x7F).toByte(), (value shr 14 and 0x7F).toByte(), (value shr 7 and 0x7F).toByte(), (value and 0x7F).toByte())

/** An ID3v2.3 or 2.4 tag of UTF-8 text frames plus [raw] frames, followed by [audio] filler bytes. */
internal fun id3(vararg frames: Pair<String, String>, version: Int = 3, raw: List<Pair<String, ByteArray>> = emptyList(), audio: Int = 32): ByteArray {
    val all = frames.map { (id, text) -> frame(id, byteArrayOf(3) + text.encodeToByteArray(), version) } +
        raw.map { (id, data) -> frame(id, data, version) }
    val body = all.fold(byteArrayOf()) { acc, f -> acc + f }
    return "ID3".latin1() + byteArrayOf(version.toByte(), 0, 0) + synchsafe(body.size) + body + ByteArray(audio) { 0x55 }
}

private fun frame(id: String, data: ByteArray, version: Int) =
    id.latin1() + (if (version == 4) synchsafe(data.size) else int32(data.size)) + byteArrayOf(0, 0) + data

internal fun txxx(description: String, value: String) = "TXXX" to (byteArrayOf(3) + description.encodeToByteArray() + byteArrayOf(0) + value.encodeToByteArray())

internal fun apic(picture: ByteArray) = "APIC" to (byteArrayOf(0) + "image/jpeg".latin1() + byteArrayOf(0, 3, 0) + picture)

private fun atom(type: String, vararg parts: ByteArray): ByteArray {
    val body = parts.fold(byteArrayOf()) { acc, p -> acc + p }
    return int32(8 + body.size) + type.latin1() + body
}

private fun dataAtom(flags: Int, payload: ByteArray) = atom("data", byteArrayOf(0, 0, 0, flags.toByte()) + ByteArray(4), payload)

internal fun mp4Text(key: String, value: String) = atom(key, dataAtom(1, value.encodeToByteArray()))
internal fun mp4Pair(key: String, number: Int, total: Int) = atom(key, dataAtom(0, byteArrayOf(0, 0, 0, number.toByte(), 0, total.toByte(), 0, 0)))
internal fun mp4Cover(picture: ByteArray) = atom("covr", dataAtom(13, picture))
internal fun mp4Free(name: String, value: String) =
    atom("----", atom("mean", ByteArray(4), "com.apple.iTunes".latin1()), atom("name", ByteArray(4), name.latin1()), dataAtom(1, value.encodeToByteArray()))

/** ftyp, a [mdat] of that many filler bytes, then moov holding the items: the tags sit past the audio, as in a real M4B. */
internal fun mp4(vararg items: ByteArray, mdat: Int = 5000): ByteArray {
    val ilst = atom("ilst", *items)
    val moov = atom("moov", atom("trak", ByteArray(40)), atom("udta", atom("meta", ByteArray(4), ilst)))
    return atom("ftyp", "M4B ".latin1(), ByteArray(4), "M4B isom".latin1()) + atom("mdat", ByteArray(mdat)) + moov
}

private fun vorbisBlock(vararg comments: String): ByteArray {
    val vendor = "test".latin1()
    return le32(vendor.size) + vendor + le32(comments.size) +
        comments.fold(byteArrayOf()) { acc, c -> acc + le32(c.encodeToByteArray().size) + c.encodeToByteArray() }
}

internal fun flac(vararg comments: String, picture: ByteArray? = null): ByteArray {
    val streamInfo = ByteArray(34)
    val vorbis = vorbisBlock(*comments)
    val pictureBlock = picture?.let { int32(3) + int32(10) + "image/jpeg".latin1() + int32(0) + ByteArray(16) + int32(it.size) + it }
    fun header(type: Int, last: Boolean, size: Int) = byteArrayOf(((if (last) 0x80 else 0) or type).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
    return "fLaC".latin1() + header(0, false, streamInfo.size) + streamInfo +
        header(4, pictureBlock == null, vorbis.size) + vorbis +
        (pictureBlock?.let { header(6, true, it.size) + it } ?: byteArrayOf())
}

internal fun opus(vararg comments: String): ByteArray =
    "OggS".latin1() + ByteArray(23) + "OpusHead".latin1() + ByteArray(11) + "OggS".latin1() + ByteArray(23) + "OpusTags".latin1() + vorbisBlock(*comments)
