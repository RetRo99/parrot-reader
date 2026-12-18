package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0108: iPhone stores and opens chapter time as Android and the web do. */
class NarrationChapterTimeTest {
    private val time = NarrationChapterTime

    @Test
    fun `a chapter part-way into its file reports and stores chapter time`() {
        assertEquals(12_000L, time.toChapterMs(fileMs = 50_000L, chapterStartInFileMs = 38_000L))
        assertEquals(50_000L, time.toFileMs(chapterMs = 12_000L, chapterStartInFileMs = 38_000L))
    }

    @Test
    fun `a chapter at the start of its file is the same in both`() {
        assertEquals(7_000L, time.toChapterMs(fileMs = 7_000L, chapterStartInFileMs = 0L))
        assertEquals(7_000L, time.toFileMs(chapterMs = 7_000L, chapterStartInFileMs = 0L))
    }

    @Test
    fun `a time before the chapter start in the file is the chapter start`() {
        assertEquals(0L, time.toChapterMs(fileMs = 30_000L, chapterStartInFileMs = 38_000L))
    }

    /** Round 2: no guess from the page. A bookmark synced from Android whose page is behind its audio opens at its own time. */
    @Test
    fun `a synced Android chapter time opens at its place in the file whatever the page shows`() {
        assertEquals(88_000L, time.toFileMs(chapterMs = 50_000L, chapterStartInFileMs = 38_000L))
    }

    @Test
    fun `a time at the chapter end opens the chapter end in the file`() {
        val start = 38_000L
        val length = 37_500L
        assertEquals(start + length, time.toFileMs(chapterMs = length, chapterStartInFileMs = start))
        assertEquals(length, time.toChapterMs(fileMs = start + length, chapterStartInFileMs = start))
    }
}
