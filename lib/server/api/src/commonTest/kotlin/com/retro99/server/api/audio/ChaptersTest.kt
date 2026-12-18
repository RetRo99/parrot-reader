package com.retro99.server.api.audio

import com.retro99.server.api.audio.ChapterFiles.box
import com.retro99.server.api.audio.ChapterFiles.chap
import com.retro99.server.api.audio.ChapterFiles.ctoc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChaptersTest {
    private val book = listOf(0L to "Opening", 60_000L to "The sea", 150_000L to "Home")
    private val expected = listOf(
        AudioChapter("Opening", 0, 60_000),
        AudioChapter("The sea", 60_000, 150_000),
        AudioChapter("Home", 150_000, 200_000),
    )

    private fun mp4(bytes: ByteArray) = normalizeChapters(Mp4Chapters.read(ByteArraySource(bytes)), 200_000)
    private fun id3(bytes: ByteArray) = normalizeChapters(Id3Chapters.read(ByteArraySource(bytes)), 200_000)

    @Test
    fun `an M4B with a Nero chpl atom gives its chapters`() {
        assertEquals(expected, mp4(ChapterFiles.nero(book, 200_000)))
    }

    @Test
    fun `a chpl atom is found when the moov atom comes before the audio`() {
        assertEquals(expected, mp4(ChapterFiles.nero(book, 200_000, moovFirst = true)))
    }

    @Test
    fun `a QuickTime chapter track gives its chapters`() {
        assertEquals(expected, mp4(ChapterFiles.quickTime(book, 200_000)))
    }

    @Test
    fun `a QuickTime chapter track with several samples per chunk and 64 bit offsets is read`() {
        assertEquals(expected, mp4(ChapterFiles.quickTime(book, 200_000, perChunk = 2, wide = true)))
    }

    @Test
    fun `QuickTime chapter titles in UTF 16 are read`() {
        val titles = listOf(0L to "Úvod", 60_000L to "Morje")
        assertEquals(listOf("Úvod", "Morje"), mp4(ChapterFiles.quickTime(titles, 200_000, utf16 = true)).map { it.title })
    }

    @Test
    fun `an MP4 without chapters gives none`() {
        val plain = ChapterFiles.ftyp + box("moov", ChapterFiles.mvhd(1000)) + box("mdat", ByteArray(100))
        assertEquals(emptyList(), mp4(plain))
    }

    @Test
    fun `broken MP4 atoms never throw and give no chapters`() {
        val good = ChapterFiles.nero(book, 200_000)
        val cases = listOf(
            ByteArray(0),
            ByteArray(7) { 1 },
            good.copyOf(good.size - 30),
            good.copyOf(40),
            ChapterFiles.ftyp + ByteArray(8) + ByteArray(50) { 0xFF.toByte() },
            ChapterFiles.ftyp + box("moov", box("udta", box("chpl", ByteArray(3)))),
            ChapterFiles.ftyp + ChapterFiles.u32(1) + "moov".encodeToByteArray() + ChapterFiles.u64(1L shl 40),
            ChapterFiles.ftyp + ChapterFiles.u32(4) + "moov".encodeToByteArray(),
        )
        cases.forEach { bytes -> mp4(bytes) }
        // A cut file keeps what it still shows, never more than it had.
        assertTrue(mp4(good.copyOf(good.size - 30)).size <= 3)
    }

    @Test
    fun `a QuickTime track whose sample table is cut gives no chapters and no crash`() {
        val good = ChapterFiles.quickTime(book, 200_000)
        for (cut in listOf(10, 25, 60, 120, 200)) mp4(good.copyOf(good.size - cut))
    }

    @Test
    fun `an ID3v24 tag gives its CHAP frames in order`() {
        val tag = ChapterFiles.id3(
            listOf(
                chap("c1", 0, 60_000, "Opening", true),
                chap("c2", 60_000, 150_000, "The sea", true),
                chap("c3", 150_000, 200_000, "Home", true),
            ),
        )
        assertEquals(expected, id3(tag))
    }

    @Test
    fun `an ID3v23 tag with padding is read`() {
        val tag = ChapterFiles.id3(listOf(chap("a", 0, 100_000, "One", false), chap("b", 100_000, 200_000, "Two", false)), v4 = false, padding = 64)
        assertEquals(listOf("One", "Two"), id3(tag).map { it.title })
    }

    @Test
    fun `a top level CTOC puts chapters in its order and leaves out the ones it does not list`() {
        val tag = ChapterFiles.id3(
            listOf(
                chap("c2", 100_000, 200_000, "Second", true),
                chap("c1", 0, 100_000, "First", true),
                chap("stray", 50_000, 60_000, "Not listed", true),
                ctoc("toc", true, listOf("c1", "c2"), true),
            ),
        )
        assertEquals(listOf("First", "Second"), id3(tag).map { it.title })
    }

    @Test
    fun `a CHAP frame without a title keeps its times and a loop in the CTOC ends`() {
        val tag = ChapterFiles.id3(listOf(chap("a", 0, 1000, null, true), ctoc("t", true, listOf("t", "a"), true)))
        assertEquals(listOf(AudioChapter("", 0, 1000)), Id3Chapters.read(ByteArraySource(tag)).let { normalizeChapters(it, 1000) })
    }

    @Test
    fun `an MP3 without chapters or without a tag gives none`() {
        assertEquals(emptyList(), id3(ChapterFiles.id3(listOf(ChapterFiles.tit2("Just a title", true)))))
        assertEquals(emptyList(), id3(ByteArray(300) { 0x55 }))
    }

    @Test
    fun `a broken ID3 tag never throws`() {
        val good = ChapterFiles.id3(listOf(chap("a", 0, 1000, "One", true), chap("b", 1000, 2000, "Two", true)))
        for (cut in 1 until good.size step 7) Id3Chapters.read(ByteArraySource(good.copyOf(cut)))
        Id3Chapters.read(ByteArraySource(good.copyOf().also { it[6] = 0x7F; it[7] = 0x7F }))
        Id3Chapters.read(ByteArraySource(good.copyOf().also { it[13] = 0x7F; it[12] = 0x7F }))
    }

    @Test
    fun `five thousand chapters are read quickly in both layouts`() {
        val many = (0 until 5000).map { it * 1000L to "Chapter ${it + 1}" }
        val total = 5_000_000L
        val fromTrack = normalizeChapters(Mp4Chapters.read(ByteArraySource(ChapterFiles.quickTime(many, total, perChunk = 3))), total)
        assertEquals(5000, fromTrack.size)
        assertEquals("Chapter 5000", fromTrack.last().title)
        assertEquals(AudioChapter("Chapter 1234", 1233_000, 1234_000), fromTrack[1233])
        val tag = ChapterFiles.id3(many.mapIndexed { i, (ms, title) -> chap("c$i", ms, ms + 1000, title, true) })
        val fromTag = normalizeChapters(Id3Chapters.read(ByteArraySource(tag)), total)
        assertEquals(5000, fromTag.size)
        assertEquals(fromTrack, fromTag)
    }

    @Test
    fun `EmbeddedChapters picks the reader by what the file is`() {
        assertEquals(3, EmbeddedChapters.read(ByteArraySource(ChapterFiles.nero(book, 200_000))).size)
        assertEquals(2, EmbeddedChapters.read(ByteArraySource(ChapterFiles.id3(listOf(chap("a", 0, 10, "a", true), chap("b", 10, 20, "b", true))))).size)
        assertEquals(emptyList(), EmbeddedChapters.read(ByteArraySource(ByteArray(40))))
    }

    // ---- the timeline

    @Test
    fun `normalizing sorts drops duplicates and chapters past the end and closes the gaps`() {
        val raw = listOf(
            AudioChapter(" B ", 50, 70),
            AudioChapter("A", 10, 20),
            AudioChapter("dup", 50, 55),
            AudioChapter("late", 500, 600),
            AudioChapter("neg", -5, 3),
        )
        assertEquals(listOf(AudioChapter("A", 0, 50), AudioChapter("B", 50, 100)), normalizeChapters(raw, 100))
        assertEquals(emptyList(), normalizeChapters(emptyList(), 100))
        assertEquals(emptyList(), normalizeChapters(listOf(AudioChapter("x", 5, 5)), null))
        assertEquals(listOf(AudioChapter("x", 0, 90)), normalizeChapters(listOf(AudioChapter("x", 5, 20)), 90))
    }

    @Test
    fun `chapters across files are shifted and a file without chapters is one chapter`() {
        val perTrack = listOf(
            listOf(AudioChapter("a", 0, 30), AudioChapter("b", 30, 100)),
            emptyList(),
            listOf(AudioChapter("c", 0, 40)),
        )
        val chapters = chaptersAcrossTracks(perTrack, listOf(100, 50, 60), listOf("t1", "t2", "t3"))
        assertEquals(
            listOf(AudioChapter("a", 0, 30), AudioChapter("b", 30, 100), AudioChapter("t2", 100, 150), AudioChapter("c", 150, 210)),
            chapters,
        )
    }

    @Test
    fun `several files with unknown lengths cannot be placed and one file needs no lengths`() {
        val one = listOf(listOf(AudioChapter("a", 0, 30), AudioChapter("b", 30, 100)))
        assertEquals(2, chaptersAcrossTracks(one, null, listOf("t")).size)
        val two = listOf(one[0], one[0])
        assertEquals(emptyList(), chaptersAcrossTracks(two, null, listOf("a", "b")))
        assertEquals(emptyList(), chaptersAcrossTracks(listOf(emptyList(), emptyList()), listOf(1, 1), listOf("a", "b")))
    }

    private val timeline = ChapterTimeline(
        chapters = listOf(AudioChapter("a", 0, 100), AudioChapter("b", 100, 250), AudioChapter("c", 250, 300)),
        trackDurationsMs = listOf(120L, 180L),
        trackCount = 2,
    )

    @Test
    fun `a place in a file maps to its chapter and back`() {
        assertEquals(0, timeline.indexAt(timeline.bookTimeMs(0, 99)!!))
        assertEquals(1, timeline.indexAt(timeline.bookTimeMs(0, 110)!!))
        assertEquals(1, timeline.indexAt(timeline.bookTimeMs(1, 129)!!))
        assertEquals(2, timeline.indexAt(timeline.bookTimeMs(1, 130)!!))
        assertEquals(1 to 0L, timeline.startOf(2) ?.let { (t, o) -> t to o - 130 })
        assertEquals(0 to 100L, timeline.startOf(1))
    }

    @Test
    fun `next goes to the following chapter and stops at the last`() {
        assertEquals(0 to 100L, timeline.next(0, 10))
        assertEquals(1 to 130L, timeline.next(0, 110))
        assertEquals(null, timeline.next(1, 140))
    }

    @Test
    fun `previous restarts a chapter after three seconds and goes back before that`() {
        val long = ChapterTimeline(
            listOf(AudioChapter("a", 0, 100_000), AudioChapter("b", 100_000, 250_000)), listOf(250_000L), 1,
        )
        assertEquals(0 to 100_000L, long.previous(0, 110_000))
        assertEquals(0 to 0L, long.previous(0, 101_000))
        assertEquals(0 to 0L, long.previous(0, 20_000))
        assertEquals(0 to 0L, long.previous(0, 1_000))
    }

    @Test
    fun `a single file needs no lengths and unknown lengths of several files give nothing`() {
        val single = ChapterTimeline(listOf(AudioChapter("a", 0, 10), AudioChapter("b", 10, 20)), null, 1)
        assertEquals(1, single.indexAt(single.bookTimeMs(0, 15)!!))
        assertEquals(0 to 10L, single.next(0, 3))
        val several = ChapterTimeline(listOf(AudioChapter("a", 0, 10)), null, 3)
        assertEquals(null, several.bookTimeMs(1, 5))
        assertEquals(null, several.next(1, 5))
        assertEquals(null, ChapterTimeline(emptyList(), null, 1).previous(0, 5))
    }

    @Test
    fun `finding the chapter among many is a search`() {
        val many = (0 until 100_000).map { AudioChapter("c$it", it * 10L, it * 10L + 10) }
        val timeline = ChapterTimeline(many, null, 1)
        assertEquals(99_999, timeline.indexAt(10_000_000))
        assertEquals(0, timeline.indexAt(-5))
        assertEquals(500, timeline.indexAt(5_005))
    }

    @Test
    fun `a seek within a chapter stays in that chapter however far the bar went`() {
        // chapters a 0-100, b 100-250, c 250-300; files 120 and 180
        assertEquals(0 to 40L, timeline.placeWithin(0, 40))
        assertEquals(0 to 99L, timeline.placeWithin(0, 5_000))
        assertEquals(0 to 100L, timeline.placeWithin(1, -7))
        assertEquals(1 to 129L, timeline.placeWithin(1, 149))
        assertEquals(null, timeline.placeWithin(9, 5))
    }
}
