package com.retro99.reader.ui.media

import androidx.media3.common.C
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NarrationTrackOrderTest {
    @Test
    fun `a file reused later in a chapter does not play before the intervening file`() {
        val amber = clip("amber", "a.mp3", 0.0)
        val blue = clip("blue", "b.mp3", 0.0)
        val coral = clip("coral", "a.mp3", 6.0)
        val pearl = clip("pearl", "a.mp3", 12.0)

        assertEquals(
            listOf(listOf(amber), listOf(blue), listOf(coral, pearl)),
            narrationTrackClips(listOf(amber, blue, coral, pearl)),
        )
    }

    @Test
    fun `adjacent clips from the same file keep one media item`() {
        val amber = clip("amber", "a.mp3", 2.0)
        val coral = clip("coral", "a.mp3", 8.0)
        val blue = clip("blue", "b.mp3", 1.0)
        assertEquals(listOf(listOf(amber, coral), listOf(blue)), narrationTrackClips(listOf(amber, coral, blue)))
    }

    @Test
    fun `a saved passage in the second visit seeks within that visit using the original file clock`() {
        val amber = clip("amber", "a.mp3", 2.0)
        val blue = clip("blue", "b.mp3", 1.0)
        val coral = clip("coral", "a.mp3", 11.0)
        val tracks = narrationTrackClips(listOf(amber, blue, coral))
        val hrefs = tracks.map { it.first().audioHref }
        val windows = reusedNarrationWindows(tracks, hrefs)

        assertEquals(0, narrationTrackIndex(hrefs, windows, amber.audioHref, amber))
        assertEquals(2, narrationTrackIndex(hrefs, windows, coral.audioHref, coral))
        assertEquals(11_000L, windows[2].startMs)
        assertEquals(17_000L, windows[2].endMs)
        assertEquals(500L, windows[2].positionInItem(11_500L))
        assertEquals(0L, windows[2].positionInItem(2_000L))
    }

    @Test
    fun `a saved file timestamp reopens the later visit without a saved sentence`() {
        val amber = clip("amber", "a.mp3", 0.0)
        val blue = clip("blue", "b.mp3", 0.0)
        val coral = clip("coral", "a.mp3", 6.0)
        val tracks = narrationTrackClips(listOf(amber, blue, coral))
        val hrefs = tracks.map { it.first().audioHref }
        val windows = reusedNarrationWindows(tracks, hrefs)

        assertEquals(2, narrationTrackIndex(hrefs, windows, amber.audioHref, null, savedFilePositionMs = 9_000L))
        assertEquals(0, narrationTrackIndex(hrefs, windows, amber.audioHref, null, savedFilePositionMs = 2_000L))
        assertEquals(1, narrationTrackIndex(hrefs, windows, blue.audioHref, null, savedFilePositionMs = 2_000L))
    }

    @Test
    fun `chapters without reused files retain full media items`() {
        val tracks = narrationTrackClips(listOf(clip("amber", "a.mp3", 2.0), clip("blue", "b.mp3", 1.0)))
        assertEquals(emptyList(), reusedNarrationWindows(tracks, tracks.map { it.first().audioHref }))
        assertEquals(2_000L, null.positionInItem(2_000L))
    }

    @Test
    fun `a repeated file visit with an omitted end contains later file positions`() {
        val last = clip("coral", "a.mp3", 11.0).copy(endTime = 0.0)
        val window = NarrationWindow(listOf(last))

        assertEquals(11_000L, window.startMs)
        assertNull(window.endMs)
        assertEquals(C.TIME_END_OF_SOURCE, window.clippingEndUs)
        assertFalse(window.contains(10_999L))
        assertTrue(window.contains(11_500L))
        assertEquals(500L, window.positionInItem(11_500L))
        assertNull(window.clipAt(10.999))
        assertEquals(last, window.clipAt(11.5))
    }

    @Test
    fun `a bounded visit takes precedence over an overlapping open ended visit on a file seek`() {
        val first = clip("amber", "a.mp3", 2.0).copy(endTime = 0.0)
        val middle = clip("blue", "b.mp3", 1.0)
        val last = clip("coral", "a.mp3", 11.0)
        val tracks = narrationTrackClips(listOf(first, middle, last))
        val hrefs = tracks.map { it.first().audioHref }
        val windows = reusedNarrationWindows(tracks, hrefs)

        assertEquals(0, narrationTrackIndex(hrefs, windows, first.audioHref, null, savedFilePositionMs = 2_500L))
        assertEquals(2, narrationTrackIndex(hrefs, windows, first.audioHref, null, savedFilePositionMs = 11_500L))
    }

    private fun clip(fragment: String, filename: String, start: Double) =
        MediaOverlayClip(Url("chapter.xhtml")!!, fragment, Url(filename)!!, start, start + 6.0)
}
