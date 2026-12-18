package com.retro99.base.file

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioFormatTest {

    private fun mime(head: ByteArray) = AudioFormat.detect(head)?.mimeType

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun knownHeadersNameTheirType() {
        assertEquals("audio/mpeg", mime("ID3\u0004".encodeToByteArray()))
        assertEquals("audio/mpeg", mime(bytes(0xFF, 0xF3, 0x44)))
        assertEquals("audio/mp4", mime(bytes(0, 0, 0, 0x20) + "ftypM4B ".encodeToByteArray()))
        assertEquals("audio/ogg", mime("OggS".encodeToByteArray()))
        assertEquals("audio/flac", mime("fLaC".encodeToByteArray()))
        assertEquals("audio/wav", mime("RIFF".encodeToByteArray()))
    }

    // Known vectors: Storyteller upload names (StorytellerTusBookUploader.withAudioExtension) stay the same.
    @Test
    fun knownHeadersNameTheirExtension() {
        assertEquals("m4b", AudioFormat.detect(bytes(0, 0, 0, 0x20) + "ftypM4A ".encodeToByteArray())?.extension)
        assertEquals("mp3", AudioFormat.detect(bytes(0xFF, 0xFB))?.extension)
        assertEquals("ogg", AudioFormat.detect("OggS".encodeToByteArray())?.extension)
        assertEquals("flac", AudioFormat.detect("fLaC".encodeToByteArray())?.extension)
        assertEquals("wav", AudioFormat.detect("RIFF".encodeToByteArray())?.extension)
    }

    @Test
    fun unknownOrShortHeadersHaveNoType() {
        assertNull(mime(ByteArray(0)))
        assertNull(mime("ID".encodeToByteArray()))
        assertNull(mime("<html>".encodeToByteArray()))
    }
}
