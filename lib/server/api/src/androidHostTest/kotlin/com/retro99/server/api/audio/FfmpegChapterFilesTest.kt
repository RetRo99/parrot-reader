package com.retro99.server.api.audio

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Real files written by ffmpeg (a 10 s silent clip with three chapters, one title not ASCII): an M4B and a MOV
 * with both a Nero chpl atom and a QuickTime chapter track, and an MP3 with an ID3v2.3 tag of CHAP and CTOC frames.
 */
class FfmpegChapterFilesTest {
    private fun file(name: String) = ByteArraySource(javaClass.getResourceAsStream("/chapters/$name")!!.readBytes())

    private val expected = listOf(
        AudioChapter("Prologue", 0, 4_000),
        AudioChapter("Šum valov", 4_000, 7_000),
        AudioChapter("Epilogue", 7_000, 10_000),
    )

    @Test
    fun `an ffmpeg M4B gives its chapters from the chpl atom`() {
        assertEquals(expected, normalizeChapters(Mp4Chapters.read(file("small-chapters.m4b")), 10_000))
    }

    @Test
    fun `an ffmpeg M4B gives the same chapters from its QuickTime chapter track alone`() {
        assertEquals(expected, normalizeChapters(Mp4Chapters.read(file("small-chapters.m4b"), useNero = false), 10_000))
        assertEquals(expected, normalizeChapters(Mp4Chapters.read(file("small-chapters.mov"), useNero = false), 10_000))
    }

    @Test
    fun `an ffmpeg MP3 gives its chapters from the ID3 tag`() {
        assertEquals(expected, normalizeChapters(Id3Chapters.read(file("small-chapters.mp3")), 10_000))
        assertEquals(3, EmbeddedChapters.read(file("small-chapters.mp3")).size)
    }
}
