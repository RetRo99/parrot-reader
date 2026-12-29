package com.retro99.reader.ui.reader

import com.retro99.epub.api.NarrationClock
import com.retro99.epub.api.SmilClip
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NarrationSaveTimeTest {

    @Test
    fun `the time is saved with a page in the narrated chapter`() {
        assertEquals(7_416L, narrationSaveTime("OEBPS/Text/ch2.xhtml", "OEBPS/Text/ch2.xhtml", 7_416L))
    }

    @Test
    fun `narration that played past a picture page with the screen off is saved in its own chapter`() {
        // 2026-12-10 user report book: the page stayed on the picture (chapter010) while narration read 91 s of chapter011.
        assertEquals("OEBPS/chapter011.xhtml", narrationAheadHref("OEBPS/chapter010.xhtml", "OEBPS/chapter011.xhtml", 91_347L, movedAway = false))
    }

    @Test
    fun `a page the person moved away from narration is saved as the page`() {
        assertNull(narrationAheadHref("OEBPS/chapter010.xhtml", "OEBPS/chapter011.xhtml", 91_347L, movedAway = true))
    }

    @Test
    fun `narration in the page's own chapter or with no time saves the page`() {
        assertNull(narrationAheadHref("OEBPS/chapter011.xhtml#p3", "OEBPS/chapter011.xhtml", 91_347L, movedAway = false))
        assertNull(narrationAheadHref("OEBPS/chapter010.xhtml", "OEBPS/chapter011.xhtml", 0L, movedAway = false))
        assertNull(narrationAheadHref("OEBPS/chapter010.xhtml", "OEBPS/chapter011.xhtml", null, movedAway = false))
        assertNull(narrationAheadHref("OEBPS/chapter010.xhtml", null, 91_347L, movedAway = false))
    }

    @Test
    fun `a page in another chapter is saved without the narration time`() {
        // Narration paused in ch3, then the page turned back to ch2.
        assertNull(narrationSaveTime("OEBPS/Text/ch2.xhtml", "OEBPS/Text/ch3.xhtml", 27_578L))
    }

    @Test
    fun `fragments do not hide the same chapter`() {
        assertEquals(5_000L, narrationSaveTime("OEBPS/Text/ch2.xhtml#p4", "OEBPS/Text/ch2.xhtml#s7", 5_000L))
    }

    @Test
    fun `an unknown chapter keeps the time and no time saves nothing`() {
        assertEquals(5_000L, narrationSaveTime("OEBPS/Text/ch2.xhtml", null, 5_000L))
        assertNull(narrationSaveTime("OEBPS/Text/ch2.xhtml", "OEBPS/Text/ch2.xhtml", 0L))
    }

    @Test
    fun `a stored position past its chapter is repaired to the chapter start`() {
        // QA-BUG-0107: 27578 ms stored for ch2, which is 22600 ms long.
        assertEquals(0L, repairedNarrationPosition(27_578L, 22_600L))
        assertEquals(0L, repairedNarrationPosition(22_600L, 22_600L))
        assertEquals(0L, repairedNarrationPosition(-5L, 22_600L))
    }

    @Test
    fun `a position inside its chapter or an unknown length is kept`() {
        assertEquals(3_015L, repairedNarrationPosition(3_015L, 22_600L))
        assertEquals(27_578L, repairedNarrationPosition(27_578L, null))
        assertEquals(null, repairedNarrationPosition(null, 22_600L))
    }

    @Test
    fun `chapter time is moved by the chapter's start in the file`() {
        assertEquals(64_655L, chapterToFileMs(26_636L, 38_019L))
        assertEquals(38_019L, chapterToFileMs(0L, 38_019L))
    }

    @Test
    fun `Play before the first page report starts the saved chapter`() {
        assertEquals("OEBPS/Text/ch2.xhtml", playChapterHref(null, "OEBPS/Text/ch2.xhtml"))
        assertEquals("OEBPS/Text/ch3.xhtml", playChapterHref("OEBPS/Text/ch3.xhtml", "OEBPS/Text/ch2.xhtml"))
        assertNull(playChapterHref(null, null))
    }


    @Test
    fun `leaving the saved chapter discards the saved place and stays left`() {
        assertEquals(true, savedChapterLeft(false, "ch2.xhtml#s3", "ch2.xhtml", "ch3.xhtml"))
        assertEquals(false, savedChapterLeft(false, "ch2.xhtml#s3", "ch2.xhtml", "ch2.xhtml"))
        assertEquals(true, savedChapterLeft(true, "ch2.xhtml", "ch3.xhtml", "ch2.xhtml"))
    }

    @Test
    fun `a book opened in another chapter than the saved one keeps the saved place`() {
        assertEquals(false, savedChapterLeft(false, "ch2.xhtml", null, "ch3.xhtml"))
        assertEquals(false, savedChapterLeft(false, "ch2.xhtml", "ch3.xhtml", "ch1.xhtml"))
        assertEquals(false, savedChapterLeft(false, null, "ch2.xhtml", "ch3.xhtml"))
    }

    @Test
    fun `chapter to file time clamps a negative chapter time and cannot overflow`() {
        assertEquals(38_019L, chapterToFileMs(-5L, 38_019L))
        assertEquals(0L, chapterToFileMs(-5L, -7L))
        assertEquals(Long.MAX_VALUE, chapterToFileMs(Long.MAX_VALUE, 38_019L))
        assertEquals(Long.MAX_VALUE, chapterToFileMs(38_019L, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, chapterToFileMs(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(0L, chapterToFileMs(0L, 0L))
    }

    @Test
    fun `the chapter's real end is the next chapter's start or the file's end not only its last clip`() {
        assertEquals(80_000L, narrationChapterEndMs(75_590L, 80_000L, 120_000L))
        assertEquals(120_000L, narrationChapterEndMs(75_590L, null, 120_000L))
        assertEquals(75_590L, narrationChapterEndMs(75_590L, 70_000L, 60_000L))
    }

    @Test
    fun `a stored position in the audio after the last clip is kept`() {
        val start = 38_019L
        val duration = narrationChapterEndMs(75_590L, 80_000L, null)!! - start
        assertEquals(40_000L, repairedNarrationPosition(40_000L, duration))
        assertEquals(0L, repairedNarrationPosition(60_000L, duration))
    }

    @Test
    fun `an unknown duration repairs only a negative position`() {
        assertEquals(0L, repairedNarrationPosition(-3L, null))
        assertEquals(20_000L, repairedNarrationPosition(20_000L, null))
    }

    @Test
    fun `a known zero length repairs any positive position`() {
        // Round 3 (e): 0 is a length, not "unknown"; a chapter with no audio holds no position.
        assertEquals(0L, repairedNarrationPosition(20_000L, 0L))
        assertEquals(0L, repairedNarrationPosition(1L, 0L))
        assertEquals(0L, repairedNarrationPosition(-3L, 0L))
        assertEquals(0L, repairedNarrationPosition(0L, 0L))
    }

    @Test
    fun `a chapter with no clips returns its stored time in its own frame`() {
        // Round 3 (c): ch0 has no audio; 20000 stored with it is no place in ch1, the next chapter with audio.
        assertEquals(0L, repairedNarrationPosition(20_000L, 0L))
        assertNull(repairedNarrationPosition(null, 0L))
    }

    @Test
    fun `trailing audio after the last clip of a file's final chapter is kept when the file's end is unknown`() {
        // Round 3 (e): ch3 ends the file; its last clip ends at 114800 but the file may run on. No next chapter, no duration: unknown.
        val start = 75_590L
        assertNull(narrationChapterEndMs(114_800L, null, null))
        val length = narrationChapterEndMs(114_800L, null, null)?.minus(start)
        assertEquals(153_800L, storedStartInFile(78_210L, length, start))
    }

    @Test
    fun `trailing audio is judged by the file's real duration when it can be read`() {
        val start = 75_590L
        val length = narrationChapterEndMs(114_800L, null, 120_000L)!! - start
        assertEquals(42_000L, repairedNarrationPosition(42_000L, length))
        assertEquals(0L, repairedNarrationPosition(44_410L, length))
    }

    @Test
    fun `Android Auto starts a stored chapter time inside the chapter's place in the file`() {
        // QA-BUG-0261: ch2 starts 38019 into the shared file and is 37571 long.
        val ch2 = NarrationChapterFrame(listOf(38_019L), 37_571L)
        assertEquals(58_019L, ch2.startInFile(20_000L))
        assertEquals(38_019L, ch2.startInFile(60_000L))
        assertEquals(38_019L, ch2.startInFile(null)) // skip to ch2: its own start, not file 0
    }

    @Test
    fun `Android Auto saves chapter time not file time`() {
        val ch2 = NarrationChapterFrame(listOf(38_019L, 0L), 37_571L)
        assertEquals(20_000L, ch2.chapterMs(0, 58_019L))
        assertEquals(0L, ch2.chapterMs(0, 30_000L)) // before the chapter's start: its start
        assertEquals(5_000L, ch2.chapterMs(1, 5_000L)) // second file: the chapter starts at its 0
        assertEquals(20_000L, fileToChapterMs(58_019L, 38_019L))
    }

    @Test
    fun `a chapter change with no sentence or stored time seeks the chapter's own start in the file`() {
        // Round 2's behaviour, pinned (g).
        assertEquals(38_019L, chapterPrepareSeek(null, null, null, null, 38_019L))
        assertEquals(40_000L, chapterPrepareSeek(null, 40_000L, null, null, 38_019L))
        assertEquals(50_000L, chapterPrepareSeek(50_000L, 40_000L, 3_015L, 37_571L, 38_019L))
        assertEquals(41_034L, chapterPrepareSeek(null, null, 3_015L, 37_571L, 38_019L))
    }

    @Test
    fun `a chapter change back to a file's first chapter seeks to 0 too`() {
        // Idle on ch2 (player at 38019), swipe back to ch1 (starts at 0): without the seek the player stays in ch2's audio.
        assertEquals(0L, samePlaylistSeek(chapterPrepareSeek(null, null, null, null, 0L), keepPosition = false))
        assertEquals(38_019L, samePlaylistSeek(38_019L, keepPosition = false))
        assertNull(samePlaylistSeek(38_019L, keepPosition = true))
    }

    @Test
    fun `a valid stored position in a later chapter of a shared file is moved into the file`() {
        assertEquals(58_019L, storedStartInFile(20_000L, 37_571L, 38_019L))
        assertEquals(38_019L, storedStartInFile(60_000L, 37_571L, 38_019L))
        assertEquals(38_019L, storedStartInFile(null, 37_571L, 38_019L))
        assertEquals(58_019L, storedStartInFile(20_000L, null, 38_019L))
    }

    @Test
    fun `a start past the end of a chapter's own file starts that chapter once the file's length is known`() {
        // One file per chapter: ch2's file is 37500 ms, the stored 60000 was never repaired before the file loaded (item b).
        assertEquals(0L, startPastFileEnd(60_000L, 37_500L, 0L))
        assertNull(startPastFileEnd(20_000L, 37_500L, 0L))
        assertNull(startPastFileEnd(60_000L, null, 0L))
    }

    @Test
    fun `a stored position exactly at the chapter's end restarts that chapter`() {
        // Decision (round 4 d): the end itself holds no place to resume, so the chapter starts again rather than skipping it.
        assertEquals(0L, startPastFileEnd(37_500L, 37_500L, 0L))
        assertEquals(0L, repairedNarrationPosition(37_500L, 37_500L))
    }

    @Test
    fun `Android Auto ends a chapter at the next chapter's start in a shared file`() {
        // ch1 is 0-38019 of the one shared file; the player runs on into ch2's audio (QA-BUG-0259).
        val ch1 = NarrationChapterFrame(listOf(0L), 38_019L, endInLastFileMs = 38_019L)
        assertEquals(false, ch1.ended(0, 30_000L))
        assertEquals(true, ch1.ended(0, 38_019L))
        assertEquals(true, ch1.ended(0, 40_000L))
    }

    @Test
    fun `Android Auto ends a chapter spanning files only in its last file`() {
        // The chapter runs through file 0 and into file 1 where the next chapter starts at 12000.
        val chapter = NarrationChapterFrame(listOf(5_000L, 0L), null, endInLastFileMs = 12_000L)
        assertEquals(false, chapter.ended(0, 50_000L))
        assertEquals(true, chapter.ended(1, 12_000L))
    }

    @Test
    fun `Android Auto leaves a chapter whose file ends it to the player's own end`() {
        val last = NarrationChapterFrame(listOf(75_586L), null, endInLastFileMs = null)
        assertEquals(false, last.ended(0, 500_000L))
    }

    // QA-BUG-0257: a chapter in two files (file 0 from 5000 for 60000 ms, file 1 from 0 for 30000 ms).
    private val twoFiles = NarrationChapterFrame(listOf(5_000L, 0L), 60_000L, lengthsInFilesMs = listOf(60_000L, 30_000L))

    @Test
    fun `Android Auto starts a stored time in the file it was saved in`() {
        assertEquals(15_000L, twoFiles.startInFile(10_000L, 0))
        assertEquals(10_000L, twoFiles.startInFile(10_000L, 1)) // the old code put this at 15000, in file 0
    }

    @Test
    fun `a stored time past the part of the chapter in its file starts that part`() {
        assertEquals(0L, twoFiles.startInFile(45_000L, 1)) // file 1 holds 30000 ms of the chapter
        assertEquals(5_000L, twoFiles.startInFile(null, 0))
    }

    @Test
    fun `the file of a stored time is the one this device saved it in`() {
        val files = listOf("a.mp3", "b.mp3")
        val clips = listOf("a.mp3", "a.mp3", "b.mp3", "b.mp3")
        assertEquals(1, narrationTrackFor(files, clips, savedFile = "b.mp3", progression = 0.1))
        assertEquals(0, narrationTrackFor(files, clips, savedFile = "a.mp3", progression = 0.9))
    }

    @Test
    fun `clips whose text source has no fragment are each their own sentence`() {
        val files = listOf("a.mp3", "b.mp3")
        val clips = listOf("a.mp3", "a.mp3", "b.mp3", "b.mp3")
        val sentences = listOf("ch.xhtml", "ch.xhtml", "ch.xhtml", "ch.xhtml").map(NarrationClock::sentenceKey)
        assertEquals(1, narrationTrackFor(files, clips, savedFile = null, progression = 0.6, clipSentences = sentences))
    }

    @Test
    fun `a fragment text source is its sentence key and a bare or empty fragment is not`() {
        assertEquals("ch.xhtml#s1", NarrationClock.sentenceKey("ch.xhtml#s1"))
        assertNull(NarrationClock.sentenceKey("ch.xhtml"))
        assertNull(NarrationClock.sentenceKey("ch.xhtml#"))
    }

    @Test
    fun `a sentence split over two files counts once when no saved file names it`() {
        val files = listOf("a.mp3", "b.mp3")
        val clips = listOf("a.mp3", "a.mp3", "b.mp3", "b.mp3")
        val sentences = listOf("s1", "s2", "s2", "s3") // s2 starts in a.mp3 and ends in b.mp3
        assertEquals(0, narrationTrackFor(files, clips, savedFile = null, progression = 0.6, clipSentences = sentences))
    }

    @Test
    fun `without the saved file the sentence at the saved progression names the file`() {
        val files = listOf("a.mp3", "b.mp3")
        val clips = listOf("a.mp3", "a.mp3", "b.mp3", "b.mp3")
        assertEquals(1, narrationTrackFor(files, clips, savedFile = null, progression = 0.6))
        assertEquals(0, narrationTrackFor(files, clips, savedFile = null, progression = 0.2))
        assertEquals(1, narrationTrackFor(files, clips, savedFile = "gone.mp3", progression = 0.9)) // a file the chapter no longer has
    }

    @Test
    fun `with no saved file and no progression a stored time starts in the first file as before`() {
        assertEquals(0, narrationTrackFor(listOf("a.mp3", "b.mp3"), listOf("a.mp3", "b.mp3"), null, null))
        assertEquals(0, narrationTrackFor(listOf("a.mp3"), emptyList(), null, 0.5))
    }

    @Test
    fun `a saved file counts only for the chapter and time it was saved with`() {
        val stored = NarrationFilePlace.encode("OEBPS/ch2.xhtml", 12_345L, "audio/b.mp3")
        assertEquals("audio/b.mp3", NarrationFilePlace.fileFor(stored, "OEBPS/ch2.xhtml", 12_345L))
        assertNull(NarrationFilePlace.fileFor(stored, "OEBPS/ch3.xhtml", 12_345L)) // another chapter
        assertNull(NarrationFilePlace.fileFor(stored, "OEBPS/ch2.xhtml", 99L)) // the position has since moved (another device)
        assertNull(NarrationFilePlace.fileFor(null, "OEBPS/ch2.xhtml", 12_345L))
        assertNull(NarrationFilePlace.fileFor("garbage", "OEBPS/ch2.xhtml", 12_345L))
    }

    @Test
    fun `an iPhone file hint only follows the exact saved reading observation`() {
        val observedAt = "2026-11-21T12:26:40Z"
        val stored = NarrationFilePlace.encode("one.xhtml", 2_500L, "blue.m4a", observedAt)
        assertEquals("blue.m4a", NarrationFilePlace.fileFor(stored, "one.xhtml", 2_500L, observedAt))
        assertNull(NarrationFilePlace.fileFor(stored, "one.xhtml", 2_500L, "2026-11-21T12:27:40Z"))
        assertNull(NarrationFilePlace.fileFor(stored, "one.xhtml", 2_500L))
        assertNull(NarrationFilePlace.fileFor(stored, "two.xhtml", 2_500L, observedAt))
        assertNull(NarrationFilePlace.fileFor(stored, "one.xhtml", 2_400L, observedAt))
        val oldRecord = NarrationFilePlace.encode("one.xhtml", 2_500L, "blue.m4a")
        assertNull(NarrationFilePlace.fileFor(oldRecord, "one.xhtml", 2_500L, observedAt))
    }

    // QA-BUG-0257 round 2: the progression estimate can name the neighbouring file near a boundary; the saved time settles it.
    private val boundaryFiles = listOf("a.mp3", "b.mp3")
    private val boundaryClips = listOf("a.mp3", "a.mp3", "b.mp3", "b.mp3")
    private val boundarySpans = listOf<Long?>(60_000L, 30_000L)

    @Test
    fun `an estimate in the second file moves back when the time is past that file's part of the chapter`() {
        // Progression 0.6 says file b, which holds only 30000 ms of the chapter; 45000 ms can only be in file a.
        assertEquals(0, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.6, savedMs = 45_000L, fileSpansMs = boundarySpans))
        assertEquals(1, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.6, savedMs = 29_999L, fileSpansMs = boundarySpans))
    }

    @Test
    fun `an estimate in the first file moves forward when the time is at or past its end`() {
        val spans = listOf<Long?>(60_000L, 90_000L) // file b holds up to 90000 ms of the chapter here
        assertEquals(1, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.2, savedMs = 60_000L, fileSpansMs = spans))
        assertEquals(0, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.2, savedMs = 59_999L, fileSpansMs = spans))
    }

    @Test
    fun `a file of unknown length holds any time and a time that fits no file keeps the estimate`() {
        assertEquals(0, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.2, savedMs = 900_000L, fileSpansMs = listOf(null, 30_000L)))
        assertEquals(0, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.2, savedMs = 900_000L, fileSpansMs = boundarySpans))
        assertEquals(1, narrationTrackFor(boundaryFiles, boundaryClips, null, 0.6, savedMs = null, fileSpansMs = boundarySpans))
    }

    @Test
    fun `the nearest file that holds the time wins over a farther one`() {
        val files = listOf("a.mp3", "b.mp3", "c.mp3")
        val clips = listOf("a.mp3", "b.mp3", "c.mp3")
        val spans = listOf<Long?>(100_000L, 20_000L, 20_000L)
        assertEquals(0, narrationTrackFor(files, clips, null, 0.5, savedMs = 50_000L, fileSpansMs = spans)) // estimate b, past its end
    }

    // QA-BUG-0259: a chapter that shares its last file with the next one ends where the next one starts, and the player
    // must know it, or it plays on into the next chapter's audio and then plays that chapter again.
    private fun clip(file: String, from: Double, to: Double) = SmilClip("ch.xhtml#p", file, from, to)

    @Test
    fun `a chapter sharing its file with the next ends where the next one starts`() {
        val ch1 = listOf(clip("shared.mp3", 0.0, 20.0), clip("shared.mp3", 20.0, 38.0))
        val ch2 = listOf(clip("shared.mp3", 38.019, 60.0))

        val frame = narrationChapterFrame(listOf("shared.mp3"), ch1, ch2)

        assertEquals(true, frame.hasOwnEnd)
        assertEquals(false, frame.ended(0, 38_018L))
        assertEquals(true, frame.ended(0, 38_019L))
        assertEquals(listOf<Long?>(38_019L), frame.lengthsInFilesMs)
    }

    @Test
    fun `a chapter whose next one is in another file or missing has no end of its own`() {
        val clips = listOf(clip("a.mp3", 0.0, 40.0))
        assertEquals(false, narrationChapterFrame(listOf("a.mp3"), clips, listOf(clip("b.mp3", 0.0, 10.0))).hasOwnEnd)
        assertEquals(false, narrationChapterFrame(listOf("a.mp3"), clips, emptyList()).hasOwnEnd)
    }

    @Test
    fun `only the last of several files is cut at the next chapter`() {
        val clips = listOf(clip("a.mp3", 5.0, 65.0), clip("b.mp3", 0.0, 25.0))
        val frame = narrationChapterFrame(listOf("a.mp3", "b.mp3"), clips, listOf(clip("b.mp3", 30.0, 50.0)))

        assertEquals(listOf<Long?>(null, 30_000L), frame.lengthsInFilesMs)
        assertEquals(false, frame.ended(0, 90_000L))
        assertEquals(true, frame.ended(1, 30_000L))
    }
}
