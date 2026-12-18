package com.retro99.server.api.audio

import com.retro99.server.api.audio.ChapterFiles.box
import com.retro99.server.api.audio.ChapterFiles.u32
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The readers take untrusted files: crafted ones must come back quickly, without a crash or a huge allocation. */
class ChapterParserSafetyTest {
    private val three = listOf(0L to "A", 1000L to "B", 2000L to "C")

    @Test(timeout = 10_000)
    fun `an stsc table of a million runs that never fill a chunk returns at once`() {
        val runs = 200_000
        val stsc = box("stsc", u32(0), u32(runs.toLong()), *Array(runs) { u32(1) + u32(0) + u32(1) })
        val stco = box("stco", u32(0), u32(200_000), *Array(200_000) { u32(1000) })
        val file = ChapterFiles.quickTime(three, 3000, stscOverride = stsc, stcoOverride = stco)
        assertEquals(emptyList(), Mp4Chapters.read(ByteArraySource(file), useNero = false))
    }

    @Test
    fun `sample sizes of two gigabytes or more are refused and a count past the box is not believed`() {
        val huge = box("stsz", u32(0), u32(0), u32(3), u32(0x80000000L), u32(5), u32(5))
        val file = ChapterFiles.quickTime(three, 3000, stszOverride = huge)
        assertEquals(emptyList(), Mp4Chapters.read(ByteArraySource(file), useNero = false))
        val lying = box("stsz", u32(0), u32(0), u32(0x7FFFFFFFL), u32(5))
        assertEquals(emptyList(), Mp4Chapters.read(ByteArraySource(ChapterFiles.quickTime(three, 3000, stszOverride = lying)), useNero = false))
    }

    @Test
    fun `an MP4 with more than 255 chapters falls back to its QuickTime track when the chpl list is cut at 255`() {
        val many = (0 until 300).map { it * 1000L to "Chapter ${it + 1}" }
        val file = ChapterFiles.quickTime(many, 300_000, udta = box("udta", ChapterFiles.chpl(many.take(255))))
        val chapters = normalizeChapters(Mp4Chapters.read(ByteArraySource(file)), 300_000)
        assertEquals(300, chapters.size)
        assertEquals("Chapter 300", chapters.last().title)
    }

    @Test(timeout = 20_000)
    fun `a chain of a hundred thousand nested CTOC frames does not overflow the stack`() {
        val n = 100_000
        val frames = ArrayList<ByteArray>()
        frames += ChapterFiles.chap("c", 0, 1000, "Only", true)
        for (i in 0 until n) frames += ChapterFiles.ctoc("t$i", i == 0, listOf(if (i == n - 1) "c" else "t${i + 1}"), true)
        val tag = ChapterFiles.id3(frames)
        Id3Chapters.read(ByteArraySource(tag)) // a normal return is the check: no StackOverflowError
    }

    @Test
    fun `no more than five thousand CHAP frames are read`() {
        val frames = (0 until 6000).map { ChapterFiles.chap("c$it", it * 10L, it * 10L + 10, "t$it", true) }
        val chapters = Id3Chapters.read(ByteArraySource(ChapterFiles.id3(frames)))
        assertTrue(chapters.size <= 5000, "read ${chapters.size}")
        assertTrue(chapters.size >= 5000)
    }
}
