package com.retro99.reader.ui.media

import com.retro99.reader.ui.reader.NarrationChapterFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Android Auto's chapter end in a shared file (QA-BUG-0259), watched only when it can end and only while playing (round 5). */
@OptIn(ExperimentalCoroutinesApi::class)
class ChapterEndWatchTest {

    private val scope = TestScope()
    private var position = 0L
    private var polls = 0
    private var ends = 0
    private val watch = ChapterEndWatch(scope, pollMs = 200L, place = { polls++; 0 to position }, onEnd = { ends++ })
    private val sharedFileCh1 = NarrationChapterFrame(listOf(0L), 38_019L, endInLastFileMs = 38_019L)

    @Test
    fun `a chapter its file's end ends is not watched`() {
        watch.chapter(NarrationChapterFrame(listOf(75_586L), null, endInLastFileMs = null))
        watch.playing(true)
        scope.advanceTimeBy(1_000L)
        assertFalse(watch.watching)
        assertEquals(0, polls)
    }

    @Test
    fun `a paused chapter is not polled`() {
        watch.chapter(sharedFileCh1)
        watch.playing(false)
        scope.advanceTimeBy(1_000L)
        assertEquals(0, polls)
    }

    @Test
    fun `playing again watches and ends the chapter at its own end once`() {
        watch.chapter(sharedFileCh1)
        watch.playing(true)
        scope.advanceTimeBy(500L)
        assertTrue(watch.watching)
        assertEquals(0, ends)
        position = 38_100L
        scope.advanceTimeBy(300L)
        scope.runCurrent()
        assertEquals(1, ends)
        scope.advanceTimeBy(1_000L)
        assertEquals(1, ends)
    }

    @Test
    fun `a pause stops the polling`() {
        watch.chapter(sharedFileCh1)
        watch.playing(true)
        scope.advanceTimeBy(500L)
        watch.playing(false)
        val pollsAtPause = polls
        scope.advanceTimeBy(2_000L)
        assertEquals(pollsAtPause, polls)
        assertFalse(watch.watching)
    }

    @Test
    fun `a new chapter while the watch runs is watched instead of the old one`() {
        // Round 6 review: chapter(newFrame) during an active poll kept polling the old frame.
        watch.chapter(sharedFileCh1)
        watch.playing(true)
        scope.advanceTimeBy(500L)
        watch.chapter(NarrationChapterFrame(listOf(38_019L), 37_567L, endInLastFileMs = 75_586L)) // ch2 of the same file
        position = 40_000L // inside ch2, past ch1's end
        scope.advanceTimeBy(1_000L)
        assertEquals(0, ends, "ch2 ended at ch1's end")
        position = 75_600L
        scope.advanceTimeBy(300L)
        assertEquals(1, ends)
    }
}
