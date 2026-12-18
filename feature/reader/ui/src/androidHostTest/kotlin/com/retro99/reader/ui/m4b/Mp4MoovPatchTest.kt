package com.retro99.reader.ui.m4b

import java.io.File
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Mp4MoovPatchTest {
    private fun atom(name: String, body: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(name.map { it.code.toByte() }.toByteArray()).put(body).array()

    private val metadata = M4bMetadata("The Book", listOf("A. Author", "B. Other"), m4bNarrator("Heart"))
    private val marks = listOf(M4bChapterMark("One", 0), M4bChapterMark("Two", 61_500))

    private fun file(vararg atoms: ByteArray) = File.createTempFile("m4b", ".m4b").apply {
        deleteOnExit(); writeBytes(atoms.reduce { a, b -> a + b })
    }

    @Test
    fun `moov grows by the udta and the atoms before it stay`() {
        val mdat = atom("mdat", ByteArray(100) { 7 })
        val moov = atom("moov", atom("mvhd", ByteArray(20)))
        val f = file(atom("ftyp", ByteArray(8)), mdat, moov)
        val udta = buildM4bUdta(marks, metadata, null)
        appendToMoov(f, udta)
        val bytes = f.readBytes()
        val moovAt = 16 + mdat.size
        assertEquals(moov.size + udta.size, ByteBuffer.wrap(bytes).getInt(moovAt))
        assertEquals(moovAt + moov.size + udta.size, bytes.size)
        assertTrue(bytes.copyOfRange(16, 16 + mdat.size).contentEquals(mdat))
    }

    @Test
    fun `chapter atom holds each start in 100 nanosecond units and each title`() {
        val udta = buildM4bUdta(marks, metadata, null)
        val text = udta.decodeToString()
        val at = text.indexOf("chpl")
        val buffer = ByteBuffer.wrap(udta, at + 4, udta.size - at - 4)
        assertEquals(0x01000000, buffer.getInt())
        buffer.getInt()
        assertEquals(2, buffer.get().toInt())
        assertEquals(0L, buffer.getLong()); assertEquals(3, buffer.get().toInt())
        buffer.position(buffer.position() + 3)
        assertEquals(615_000_000L, buffer.getLong())
    }

    @Test
    fun `tags carry title author narrator and cover`() {
        val cover = byteArrayOf(1, 2, 3, 4)
        val udta = buildM4bUdta(marks, metadata, cover)
        val latin = udta.toString(Charsets.ISO_8859_1)
        assertTrue("The Book" in latin)
        assertTrue("A. Author, B. Other" in latin)
        assertTrue("Parrot · Heart" in udta.decodeToString())
        assertTrue("covr" in latin)
        assertTrue(latin.contains(cover.toString(Charsets.ISO_8859_1)))
        assertTrue(latin.contains("©nam") && latin.contains("©wrt"))
    }

    @Test
    fun `a moov that is not last is refused and the file is untouched`() {
        val f = file(atom("moov", atom("mvhd")), atom("mdat", ByteArray(4)))
        val before = f.readBytes()
        assertFailsWith<IllegalStateException> { appendToMoov(f, buildM4bUdta(marks, metadata, null)) }
        assertTrue(before.contentEquals(f.readBytes()))
    }

    @Test
    fun `more than 255 chapters keep the first 255`() {
        val many = List(300) { M4bChapterMark("c$it", it * 1000L) }
        val udta = buildM4bUdta(many, metadata, null)
        val at = udta.decodeToString().indexOf("chpl")
        assertEquals(255, udta[at + 4 + 8].toInt() and 0xFF)
    }

    @Test
    fun `an mdat with a 64 bit size is walked over`() {
        val body = ByteArray(40)
        val big = ByteBuffer.allocate(16 + body.size).putInt(1).put("mdat".map { it.code.toByte() }.toByteArray()).putLong(16L + body.size).put(body).array()
        val moov = atom("moov", atom("mvhd", ByteArray(20)))
        val f = file(atom("ftyp", ByteArray(8)), big, moov)
        appendToMoov(f, buildM4bUdta(marks, metadata, null))
        assertEquals(moov.size + buildM4bUdta(marks, metadata, null).size, ByteBuffer.wrap(f.readBytes()).getInt(16 + big.size))
    }
}

class Mp4ChaptersTest {
    private fun box(name: String, body: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(name.map { it.code.toByte() }.toByteArray()).put(body).array()

    private fun muxerLikeFile(): File {
        val mvhd = box("mvhd", ByteArray(100)) // version 0; next_track_ID (last 4 bytes) = 0 -> set to 2 below
        ByteBuffer.wrap(mvhd).putInt(8 + 96, 2)
        val tkhdBody = ByteArray(84).also { ByteBuffer.wrap(it).putInt(12, 1) }
        val moov = box("moov", mvhd + box("trak", box("tkhd", tkhdBody) + box("mdia")))
        return File.createTempFile("qtc", ".m4b").apply {
            deleteOnExit(); writeBytes(box("ftyp", ByteArray(8)) + box("mdat", ByteArray(50) { 9 }) + moov)
        }
    }

    private fun find(bytes: ByteArray, from: Int, to: Int, name: String): Pair<Int, Int>? {
        var at = from
        while (at + 8 <= to) {
            val size = ByteBuffer.wrap(bytes).getInt(at)
            if (bytes.copyOfRange(at + 4, at + 8).decodeToString() == name) return at to at + size
            at += size
        }
        return null
    }

    @Test
    fun `chapter track names every chapter with its length and its sample is the title`() {
        val f = muxerLikeFile()
        val marks = listOf(M4bChapterMark("One", 0), M4bChapterMark("Zwei é", 61_500))
        writeM4bAtoms(f, buildM4bUdta(marks, M4bMetadata("T", listOf("A"), "Parrot"), null), marks, 100_000)
        val b = f.readBytes()
        val bb = ByteBuffer.wrap(b)
        val (moovAt, moovEnd) = find(b, 0, b.size, "moov")!!
        val (trak1, trak1End) = find(b, moovAt + 8, moovEnd, "trak")!!
        val tref = find(b, trak1 + 8, trak1End, "tref")!!
        assertEquals(2, bb.getInt(tref.first + 8 + 8)) // tref > chap > track id
        val (mvhd, _) = find(b, moovAt + 8, moovEnd, "mvhd")!!
        assertEquals(3, bb.getInt(mvhd + 8 + 96)) // next_track_ID moved on
        // the text track: second trak
        val (trak2, trak2End) = find(b, trak1End, moovEnd, "trak")!!
        val text = b.copyOfRange(trak2, trak2End).toString(Charsets.ISO_8859_1)
        assertTrue("text" in text && "stts" in text && "stco" in text)
        val stco = text.indexOf("stco") + trak2
        val samplesAt = bb.getInt(stco + 12)
        assertEquals(moovEnd, samplesAt)
        val len = bb.getShort(samplesAt).toInt()
        assertEquals("One", String(b, samplesAt + 2, len))
        val second = samplesAt + 2 + len
        assertEquals("Zwei é", String(b, second + 2, bb.getShort(second).toInt(), Charsets.UTF_8))
        val stts = text.indexOf("stts") + trak2
        assertEquals(61_500, bb.getInt(stts + 16)) // first sample length = start of the second chapter
        assertEquals(38_500, bb.getInt(stts + 24))
        assertEquals(b.size, second + 2 + "Zwei é".encodeToByteArray().size)
    }
}
