package com.retro99.books.data.audio

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Damaged and hostile files: the reader finishes, reads a bounded amount and keeps what it read before the damage. */
class AudioHostileTest {

    private class Counting(private val bytes: ByteArray) : RangeSource {
        override val size = bytes.size.toLong()
        var reads = 0
        override suspend fun read(offset: Long, length: Int): ByteArray {
            reads++
            return BytesSource(bytes).read(offset, length)
        }
    }

    private fun box(type: String, size: Int, body: ByteArray = ByteArray(maxOf(0, size - 8))) =
        byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) + type.encodeToByteArray() + body

    private val ftyp = mp4().copyOfRange(0, 24)
    private val moovWithTitle = mp4(mp4Text("©nam", "Found")).let { it.copyOfRange(it.size - moovSize(it), it.size) }
    private fun moovSize(file: ByteArray) = ((file.size - 28 - 5008)).let { it }

    @Test
    fun `an mp4 with zero size boxes and a size smaller than its header ends without a hang`() = runTest {
        assertEquals(AudioTags(), readAudioTags(BytesSource(ftyp + box("free", 0))))
        assertEquals(AudioTags(), readAudioTags(BytesSource(ftyp + box("free", 4, ByteArray(20)))))
    }

    @Test
    fun `an mp4 box that declares a size of a terabyte ends the walk`() = runTest {
        val huge = byteArrayOf(0, 0, 0, 1) + "mdat".encodeToByteArray() + byteArrayOf(0, 0, 1, 0, 0, 0, 0, 0)
        assertEquals(AudioTags(), readAudioTags(BytesSource(ftyp + huge + moovWithTitle)))
    }

    @Test
    fun `an mp4 with a truncated moov gives empty tags`() = runTest {
        val file = mp4(mp4Text("©nam", "Cut"))
        assertEquals(AudioTags(), readAudioTags(BytesSource(file.copyOf(file.size - 30))))
    }

    @Test
    fun `an mp4 of twenty thousand tiny boxes is read for at most ten thousand of them`() = runTest {
        val file = mp4(mp4Text("©nam", "Late"))
        val source = Counting(ftyp + ByteArray(0).let { (1..20_000).fold(byteArrayOf()) { acc, _ -> acc + box("free", 8) } } + file.copyOfRange(28, file.size))
        val tags = readAudioTags(source)
        assertNull(tags.title)
        assertTrue(source.reads <= 10_001, "reads: ${source.reads}")
    }

    @Test
    fun `a flac with no last block flag and fifty thousand empty blocks is read for at most ten thousand`() = runTest {
        val blocks = (1..50_000).fold(byteArrayOf()) { acc, _ -> acc + byteArrayOf(1, 0, 0, 0) }
        val source = Counting("fLaC".encodeToByteArray() + blocks)
        assertEquals(AudioTags(), readAudioTags(source))
        assertTrue(source.reads <= 10_001, "reads: ${source.reads}")
    }

    @Test
    fun `a flac picture over ten megabytes is left out and the comments are kept`() = runTest {
        val tags = readAudioTags(BytesSource(flac("TITLE=Kept", picture = ByteArray(10 * 1024 * 1024 + 1) { 1 })))
        assertEquals("Kept", tags.title)
        assertNull(tags.cover)
    }

    @Test
    fun `an ID3 cover over ten megabytes is left out and the title is kept`() = runTest {
        val tags = readAudioTags(BytesSource(id3("TIT2" to "Kept", raw = listOf(apic(ByteArray(10 * 1024 * 1024 + 1) { 1 })))))
        assertEquals("Kept", tags.title)
        assertNull(tags.cover)
    }

    @Test
    fun `a frame declaring an enormous size keeps the frames before it`() = runTest {
        val file = id3("TIT2" to "Before", raw = listOf("TALB" to byteArrayOf(3, 65)))
        // Patch the second frame's size (4 bytes at its header) to Int.MAX_VALUE
        val second = file.indexOfSequence("TALB".encodeToByteArray())
        file[second + 4] = 0x7F; file[second + 5] = 0xFF.toByte(); file[second + 6] = 0xFF.toByte(); file[second + 7] = 0xFF.toByte()
        assertEquals("Before", readAudioTags(BytesSource(file)).title)
    }

    @Test
    fun `an ID3v2 point 4 tag with an extended header reads its frames after it`() = runTest {
        val plain = id3("TIT2" to "After", version = 4)
        val body = plain.copyOfRange(10, plain.size)
        val extended = byteArrayOf(0, 0, 0, 6, 1, 0) // size 6, one flag byte, no flags
        val file = plain.copyOfRange(0, 10) + extended + body
        file[5] = 0x40
        val size = file.size - 10 - 32
        file[6] = (size shr 21 and 0x7F).toByte(); file[7] = (size shr 14 and 0x7F).toByte(); file[8] = (size shr 7 and 0x7F).toByte(); file[9] = (size and 0x7F).toByte()
        assertEquals("After", readAudioTags(BytesSource(file)).title)
    }

    @Test
    fun `an ID3v2 point 3 tag with an extended header of an impossible size gives empty tags`() = runTest {
        val plain = id3("TIT2" to "Lost")
        val file = plain.copyOfRange(0, 10) + byteArrayOf(-1, -1, -1, -1) + plain.copyOfRange(10, plain.size)
        file[5] = 0x40
        assertNull(readAudioTags(BytesSource(file)).title)
    }

    @Test
    fun `an unsynchronised v2 point 4 frame is restored before it is read`() = runTest {
        // "a", y with diaeresis (0xFF), "b" written as 61 FF 00 62
        val frame = byteArrayOf(0, 0x61, 0xFF.toByte(), 0, 0x62)
        val file = id3(version = 4, raw = listOf("TIT2" to frame)).also { }
        val flagged = flagFrame(file, "TIT2", 0x02)
        assertEquals("aÿb", readAudioTags(BytesSource(flagged)).title)
    }

    @Test
    fun `a v2 point 4 frame with a data length indicator is read without the length`() = runTest {
        val file = flagFrame(id3(version = 4, raw = listOf("TIT2" to byteArrayOf(0, 0, 0, 3, 3, 0x41, 0x42))), "TIT2", 0x01)
        assertEquals("AB", readAudioTags(BytesSource(file)).title)
    }

    @Test
    fun `an encrypted or compressed frame is skipped`() = runTest {
        val file = flagFrame(id3(version = 4, raw = listOf("TIT2" to byteArrayOf(3, 0x41, 0x42))), "TIT2", 0x04)
        assertNull(readAudioTags(BytesSource(file)).title)
        val compressed = flagFrame(id3(version = 4, raw = listOf("TIT2" to byteArrayOf(3, 0x41, 0x42))), "TIT2", 0x08)
        assertNull(readAudioTags(BytesSource(compressed)).title)
    }

    /** Sets the second flag byte of the frame [id]. */
    private fun flagFrame(file: ByteArray, id: String, flags: Int): ByteArray {
        val at = file.indexOfSequence(id.encodeToByteArray())
        assertTrue(at >= 0)
        return file.copyOf().also { it[at + 9] = flags.toByte() }
    }

    private fun ByteArray.indexOfSequence(s: ByteArray): Int {
        for (i in 0..size - s.size) if (s.indices.all { this[i + it] == s[it] }) return i
        return -1
    }

    @Test
    fun `a vorbis entry of an enormous length keeps the comments before it`() = runTest {
        val file = opus("TITLE=Kept")
        val countAt = file.indexOfSequence("test".encodeToByteArray()) + 4
        file[countAt] = 2
        val tags = readAudioTags(BytesSource(file + byteArrayOf(-1, -1, -1, 0x7F)))
        assertEquals("Kept", tags.title)
    }

    @Test
    fun `a vorbis vendor of an enormous length gives empty tags and does not throw`() = runTest {
        val file = opus("TITLE=Lost")
        val vendorAt = file.indexOfSequence("OpusTags".encodeToByteArray()) + 8
        file[vendorAt] = -1; file[vendorAt + 1] = -1; file[vendorAt + 2] = -1; file[vendorAt + 3] = 0x7F
        assertNull(readAudioTags(BytesSource(file)).title)
    }
}
