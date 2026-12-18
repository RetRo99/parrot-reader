package com.retro99.reader.ui.m4b

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Finishes a MediaMuxer file: rebuilds its `moov` with [udta] (tags, Nero chapters) and a QuickTime chapter
 * track (a `text` track that the audio track names in `tref/chap`; Apple players and Audiobookshelf read it),
 * and writes the chapter titles as that track's samples straight after `moov`. Nothing before `moov` moves.
 * Needs MediaMuxer's shape: `moov` last, version 0 `mvhd` and `tkhd`, the audio track first.
 */
fun writeM4bAtoms(file: File, udta: ByteArray, marks: List<M4bChapterMark>, totalMs: Long) {
    RandomAccessFile(file, "rw").use { raf ->
        val (moovAt, moovSize) = findMoov(raf)
        check(m4bFitsInThirtyTwoBits(raf.length(), udta.size + marks.sumOf { it.title.length * 3L + 400 } + 2_000)) { "file too large for 32-bit offsets" }
        val moov = ByteArray((moovSize - 8).toInt()).also { raf.seek(moovAt + 8); raf.readFully(it) }
        val children = boxes(moov)
        val mvhd = checkNotNull(children.firstOrNull { it.name == "mvhd" }) { "no mvhd" }
        val trak = checkNotNull(children.firstOrNull { it.name == "trak" && (children.count { c -> c.name == "trak" } == 1 || moov.copyOfRange(it.start, it.end).toString(Charsets.ISO_8859_1).contains("soun")) }) { "no audio trak" }
        check(moov[mvhd.start + 8] == 0.toByte()) { "mvhd is not version 0" }
        val nextIdAt = mvhd.start + 8 + 96
        val newId = ByteBuffer.wrap(moov).getInt(nextIdAt)
        ByteBuffer.wrap(moov).putInt(nextIdAt, newId + 1)
        val trakBody = moov.copyOfRange(trak.start + 8, trak.end)
        val tkhd = checkNotNull(boxes(trakBody).firstOrNull { it.name == "tkhd" }) { "no tkhd" }
        check(trakBody[tkhd.start + 8] == 0.toByte()) { "tkhd is not version 0" }
        val tref = box("tref", box("chap", int(newId)))
        val newTrak = box("trak", trakBody.copyOfRange(0, tkhd.end) + tref + trakBody.copyOfRange(tkhd.end, trakBody.size))
        val samples = marks.map { m -> m.title.encodeToByteArray().let { short(it.size) + it } }
        val untilText = moov.copyOfRange(0, trak.start) + newTrak + moov.copyOfRange(trak.end, moov.size)
        val textSize = textTrack(newId, marks, samples, totalMs, 0).size
        val newMoovSize = 8 + untilText.size + textSize + udta.size
        val text = textTrack(newId, marks, samples, totalMs, moovAt + newMoovSize)
        raf.setLength(moovAt)
        raf.seek(moovAt)
        raf.writeInt(newMoovSize.toInt())
        raf.write("moov".encodeToByteArray())
        raf.write(untilText); raf.write(text); raf.write(udta)
        samples.forEach { raf.write(it) }
    }
}

private class Atom(val name: String, val start: Int, val end: Int)

private fun boxes(bytes: ByteArray): List<Atom> {
    val out = mutableListOf<Atom>()
    var at = 0
    val b = ByteBuffer.wrap(bytes)
    while (at + 8 <= bytes.size) {
        val size = b.getInt(at)
        check(size >= 8 && at + size <= bytes.size) { "bad atom size $size" }
        out += Atom(bytes.copyOfRange(at + 4, at + 8).decodeToString(), at, at + size)
        at += size
    }
    return out
}

private fun findMoov(raf: RandomAccessFile): Pair<Long, Long> {
    var offset = 0L
    while (offset + 8 <= raf.length()) {
        raf.seek(offset)
        var size = raf.readInt().toLong() and 0xFFFFFFFFL
        val name = ByteArray(4).also { raf.readFully(it) }.decodeToString()
        if (size == 1L) { check(name != "moov") { "moov with a 64-bit size" }; size = raf.readLong() }
        check(size >= 8) { "bad atom $name" }
        if (name == "moov") { check(offset + size == raf.length()) { "moov is not the last atom" }; return offset to size }
        offset += size
    }
    error("no moov atom")
}

private fun int(v: Int) = ByteBuffer.allocate(4).putInt(v).array()
private fun short(v: Int) = ByteBuffer.allocate(2).putShort(v.toShort()).array()
private fun box(name: String, body: ByteArray) = int(8 + body.size) + name.encodeToByteArray() + body
private fun ints(vararg v: Int) = v.fold(ByteArray(0)) { a, x -> a + int(x) }

private fun textTrack(id: Int, marks: List<M4bChapterMark>, samples: List<ByteArray>, totalMs: Long, samplesAt: Long): ByteArray {
    val durations = marks.mapIndexed { i, m -> ((marks.getOrNull(i + 1)?.startMs ?: totalMs) - m.startMs).coerceAtLeast(0) }
    val tkhd = box("tkhd", ints(0, 0, 0, id, 0, totalMs.toInt(), 0, 0, 0) + ByteArray(2 + 2 + 2 + 2) + identityMatrix() + ints(0, 0))
    val mdhd = box("mdhd", ints(0, 0, 0, 1000, totalMs.toInt()) + byteArrayOf(0x55, 0xC4.toByte(), 0, 0))
    val hdlr = box("hdlr", ints(0) + "mhlr".encodeToByteArray() + "text".encodeToByteArray() + ByteArray(12) + byteArrayOf(0))
    val gmhd = box("gmhd", box("gmin", ints(0) + short(0x40) + short(0x8000) + short(0x8000) + short(0x8000) + short(0) + short(0)) + box("text", identityMatrix()))
    val dinf = box("dinf", box("dref", ints(0, 1) + box("url ", ints(1))))
    val entry = box("text", ByteArray(6) + short(1) + ints(0, 0) + ByteArray(6 + 8 + 8 + 2 + 2 + 1 + 2 + 6 + 1))
    val stsd = box("stsd", ints(0, 1) + entry)
    val stts = box("stts", ints(0, durations.size) + durations.fold(ByteArray(0)) { a, d -> a + ints(1, d.toInt()) })
    val stsc = box("stsc", ints(0, 1, 1, samples.size, 1))
    val stsz = box("stsz", ints(0, 0, samples.size) + samples.fold(ByteArray(0)) { a, s -> a + int(s.size) })
    val stco = box("stco", ints(0, 1, samplesAt.toInt()))
    val minf = box("minf", gmhd + dinf + box("stbl", stsd + stts + stsc + stsz + stco))
    return box("trak", tkhd + box("mdia", mdhd + hdlr + minf))
}

private fun identityMatrix() = ints(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
