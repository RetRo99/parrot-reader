package com.retro99.reader.ui.media

import com.retro99.epub.api.SmilClip
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeadlessNarrationPlanTest {
    private val chapter = Url("chapter.xhtml")!!
    private val amber = SmilClip("chapter.xhtml#amber", "a.mp3", 2.0, 8.0)
    private val blue = SmilClip("chapter.xhtml#blue", "b.mp3", 1.0, 7.0)
    private val coral = SmilClip("chapter.xhtml#coral", "a.mp3", 11.0, 17.0)
    private val reusedFileClips = listOf(amber, blue, coral)

    @Test
    fun `headless playback follows visits in SMIL order`() {
        val plan = assertNotNull(headlessNarrationPlan(chapter, reusedFileClips))

        assertEquals(listOf("a.mp3", "b.mp3", "a.mp3"), plan.files.map { it.toString() })
        assertEquals(
            listOf(2_000L to 8_000L, 1_000L to 7_000L, 11_000L to 17_000L),
            plan.windows.map { it.startMs to it.endMs },
        )
        assertEquals(0, plan.initialTrack)
        assertEquals(0L, plan.positionInItemMs)
    }

    @Test
    fun `saved chapter time picks the right visit and maps to the original file clock`() {
        val first = assertNotNull(headlessNarrationPlan(chapter, reusedFileClips, savedMs = 500, savedFile = "a.mp3"))
        val middle = assertNotNull(headlessNarrationPlan(chapter, reusedFileClips, savedMs = 500, savedFile = "b.mp3"))
        val last = assertNotNull(headlessNarrationPlan(chapter, reusedFileClips, savedMs = 9_500, savedFile = "a.mp3"))

        assertEquals(0, first.initialTrack)
        assertEquals(1, middle.initialTrack)
        assertEquals(2, last.initialTrack)
        for ((plan, savedMs) in listOf(first to 500L, middle to 500L, last to 9_500L)) {
            assertEquals(500L, plan.positionInItemMs)
            val fileMs = plan.windows[plan.initialTrack].startMs + plan.positionInItemMs
            assertEquals(savedMs, plan.frame.chapterMs(plan.initialTrack, fileMs))
        }
    }

    @Test
    fun `progression alone can start the later visit to a file`() {
        val plan = assertNotNull(headlessNarrationPlan(chapter, reusedFileClips, progression = 0.9))

        assertEquals(2, plan.initialTrack)
        assertEquals(0L, plan.positionInItemMs)
    }

    @Test
    fun `headless playback restores an open ended final visit using its file clock`() {
        val clips = listOf(amber, blue, coral.copy(clipEnd = 0.0))
        val next = SmilClip("next.xhtml#one", "a.mp3", 12.0, 16.0)
        val plan = assertNotNull(headlessNarrationPlan(chapter, clips, listOf(next), savedMs = 12_000, savedFile = "a.mp3"))

        assertEquals(2, plan.initialTrack)
        assertEquals(3_000L, plan.positionInItemMs)
        assertEquals(12_000L, plan.frame.chapterMs(2, plan.windows[2].startMs + plan.positionInItemMs))
    }

    @Test
    fun `an ordinary chapter sharing one file still uses its original end and file seek`() {
        val next = SmilClip("next.xhtml#one", "a.mp3", 20.0, 24.0)
        val plan = assertNotNull(headlessNarrationPlan(chapter, listOf(amber, coral), listOf(next), savedMs = 500))

        assertEquals(listOf("a.mp3"), plan.files.map { it.toString() })
        assertTrue(plan.windows.isEmpty())
        assertEquals(2_500L, plan.positionInItemMs)
        assertFalse(plan.frame.ended(0, 19_999L))
        assertTrue(plan.frame.ended(0, 20_000L))
    }
}
