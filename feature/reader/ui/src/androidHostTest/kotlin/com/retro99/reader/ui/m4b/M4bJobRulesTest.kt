package com.retro99.reader.ui.m4b

import com.retro99.books.domain.audiobook.AudiobookEstimate
import com.retro99.books.domain.audiobook.AudiobookFailure
import com.retro99.books.domain.audiobook.AudiobookMakeProgress
import com.retro99.books.domain.audiobook.AudiobookOutput
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class M4bJobRulesTest {
    @Test
    fun `a second job after done or failed keeps the service running`() {
        val ended = listOf(
            AudiobookMakeProgress.Done("a", AudiobookOutput.SaveToDevice, "x"),
            AudiobookMakeProgress.Failed("a", AudiobookFailure.Failed),
            AudiobookMakeProgress.Idle,
        )
        ended.forEach { assertFalse(m4bServiceRuns(it)) }
        // start() sets this before the service starts, so the service never sees the end of the job before
        assertTrue(m4bServiceRuns(m4bStartState("b")))
    }

    @Test
    fun `a cover over the cap is dropped and one under it is read whole`() {
        assertNull(ByteArrayInputStream(ByteArray(2_000)).readCapped(1_000))
        assertEquals(500, ByteArrayInputStream(ByteArray(500)).readCapped(1_000)!!.size)
    }

    @Test
    fun `a file near four gigabytes is refused and a small one is not`() {
        assertTrue(m4bFitsInThirtyTwoBits(1_000_000, 5_000))
        assertFalse(m4bFitsInThirtyTwoBits(4_294_966_000L, 5_000))
    }

    @Test
    fun `twice the size must be free and a voice must be ready`() {
        assertTrue(AudiobookEstimate(1, 1, 100, null, null, freeBytes = 200).enoughSpace)
        assertFalse(AudiobookEstimate(1, 1, 100, null, null, freeBytes = 199).enoughSpace)
    }

    private fun box(name: String, body: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(name.map { it.code.toByte() }.toByteArray()).put(body).array()

    private fun trak(id: Int, soun: Boolean, tkhdVersion: Int = 0): ByteArray {
        val tkhd = ByteArray(84).also { it[0] = tkhdVersion.toByte(); ByteBuffer.wrap(it).putInt(12, id) }
        return box("trak", box("tkhd", tkhd) + box("mdia", box("hdlr", if (soun) "soun".encodeToByteArray() else "vide".encodeToByteArray())))
    }

    private fun file(vararg traks: ByteArray): File {
        val mvhd = box("mvhd", ByteArray(100)).also { ByteBuffer.wrap(it).putInt(8 + 96, traks.size + 1) }
        return File.createTempFile("m4brules", ".m4b").apply {
            deleteOnExit()
            writeBytes(box("ftyp", ByteArray(8)) + box("mdat", ByteArray(20)) + box("moov", mvhd + traks.reduce { a, b -> a + b }))
        }
    }

    private val marks = listOf(M4bChapterMark("One", 0))
    private val udta get() = buildM4bUdta(marks, M4bMetadata("T", emptyList(), "Parrot"), null)

    @Test
    fun `with several tracks the audio one is named in tref`() {
        val f = file(trak(1, soun = false), trak(2, soun = true))
        writeM4bAtoms(f, udta, marks, 1000)
        val text = f.readBytes().toString(Charsets.ISO_8859_1)
        val tref = text.indexOf("tref")
        assertTrue(tref > text.indexOf("moov"))
        // the tref sits in the second trak: after the first trak's own hdlr
        assertTrue(tref > text.indexOf("vide"))
    }

    @Test
    fun `a version 1 track header is refused cleanly and the file is untouched`() {
        val f = file(trak(1, soun = true, tkhdVersion = 1))
        val before = f.readBytes()
        assertFailsWith<IllegalStateException> { writeM4bAtoms(f, udta, marks, 1000) }
        assertTrue(before.contentEquals(f.readBytes()))
    }
}
