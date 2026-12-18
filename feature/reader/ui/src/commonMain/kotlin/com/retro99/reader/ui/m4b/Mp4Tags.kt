package com.retro99.reader.ui.m4b

import okio.Buffer

/**
 * The `udta` atom that goes at the end of a file's `moov`: Nero chapters (`chpl`, which ffprobe,
 * Audiobookshelf, VLC and most audiobook players read) and iTunes tags (`meta/ilst`: title, artist, album,
 * writer = narrator, comment, cover). Pure bytes, so a host test can read them back.
 * shortcut: `chpl` holds 255 chapters at most (one count byte) and titles are cut at 255 bytes; a longer book
 * keeps its first 255 markers.
 */
fun buildM4bUdta(marks: List<M4bChapterMark>, metadata: M4bMetadata, coverJpeg: ByteArray?): ByteArray {
    val author = metadata.authors.joinToString(", ")
    val items = Buffer().apply {
        write(textItem("©nam", metadata.title))
        if (author.isNotEmpty()) {
            write(textItem("©ART", author))
            write(textItem("aART", author))
        }
        write(textItem("©alb", metadata.title))
        write(textItem("©wrt", metadata.narrator))
        write(textItem("©cmt", "Narrated by ${metadata.narrator}"))
        write(textItem("©gen", "Audiobook"))
        if (coverJpeg != null) write(box("covr", dataBox(13, coverJpeg)))
    }.readByteArray()
    val hdlr = box("hdlr", Buffer().apply {
        writeInt(0); writeInt(0); writeUtf8("mdir"); writeUtf8("appl"); writeInt(0); writeInt(0); writeByte(0)
    }.readByteArray())
    val meta = box("meta", Buffer().apply { writeInt(0); write(hdlr); write(box("ilst", items)) }.readByteArray())
    val chapters = marks.take(255)
    val chpl = box("chpl", Buffer().apply {
        writeInt(0x01000000); writeInt(0); writeByte(chapters.size)
        for (mark in chapters) {
            writeLong(mark.startMs * 10_000)
            val title = mark.title.encodeToByteArray().let { if (it.size > 255) it.copyOf(255) else it }
            writeByte(title.size); write(title)
        }
    }.readByteArray())
    return box("udta", chpl + meta)
}

private fun textItem(name: String, value: String): ByteArray = box(name, dataBox(1, value.encodeToByteArray()))

private fun dataBox(type: Int, payload: ByteArray): ByteArray =
    box("data", Buffer().apply { writeInt(type); writeInt(0); write(payload) }.readByteArray())

/** An atom; names may start with the © byte (0xA9), which is one byte in the file, not UTF-8's two. */
private fun box(name: String, body: ByteArray): ByteArray = Buffer().apply {
    writeInt(8 + body.size)
    name.forEach { writeByte(it.code) }
    write(body)
}.readByteArray()
