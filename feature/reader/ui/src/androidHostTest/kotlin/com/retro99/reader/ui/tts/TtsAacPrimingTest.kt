package com.retro99.reader.ui.tts

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import okio.Path.Companion.toOkioPath
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** RA-25: prepared sentences skip their encoder's priming, but only a priming recorded when the file was written. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsAacPrimingTest {

    private val directory = kotlin.io.path.createTempDirectory("aac-priming").toFile()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `RA-25 - a prepared file starts after its recorded priming`() {
        val file = File(directory, "sentence.m4a").apply { writeBytes(ByteArray(64)) }

        assertEquals(85_333L, ttsMediaItem(item(file, clipStartUs = 85_333L)).clippingConfiguration.startPositionUs)
    }

    @Test
    fun `RA-25 review - a file without a recorded priming plays whole, whoever wrote it`() {
        // An m4a from an iPhone, an older version or an unmeasured encoder: no gapless boxes, no record.
        val file = mp4("other.m4a")
        val wav = File(directory, "live.wav").apply { writeBytes(ByteArray(64)) }

        assertEquals(0L, ttsMediaItem(item(file)).clippingConfiguration.startPositionUs)
        assertEquals(0L, ttsMediaItem(item(wav)).clippingConfiguration.startPositionUs)
    }

    @Test
    fun `RA-25 review - only a measured encoder's priming is recorded`() {
        assertEquals(85_333L, aacPrimingUs("c2.android.aac.encoder", 24_000))
        assertNull(aacPrimingUs("c2.vendor.aac.encoder", 24_000), "an encoder never measured")
        assertNull(aacPrimingUs(null, 24_000))
    }

    /** The boxes MediaMuxer writes, without edts: ftyp, then moov holding mdhd (timescale 24 kHz). */
    private fun mp4(name: String): File {
        val mdhd = box("mdhd", ByteBuffer.allocate(24).put(0).put(ByteArray(3)).putInt(0).putInt(0).putInt(24_000).putInt(25_600).array())
        val bytes = box("ftyp", "mp42".toByteArray()) + box("moov", box("trak", box("mdia", mdhd))) + box("mdat", ByteArray(16))
        return File(directory, name).apply { writeBytes(bytes) }
    }

    private fun box(type: String, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(ByteBuffer.allocate(4).putInt(body.size + 8).array())
        write(type.toByteArray())
        write(body)
    }.toByteArray()

    private fun item(file: File, clipStartUs: Long = 0L) =
        TtsEnginePlayerItem("0", file.toOkioPath(), "t", "a", "d", null, clipStartUs = clipStartUs)
}
