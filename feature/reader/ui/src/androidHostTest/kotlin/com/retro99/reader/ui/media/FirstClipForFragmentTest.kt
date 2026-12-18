package com.retro99.reader.ui.media

import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirstClipForFragmentTest {
    private fun clip(fragment: String, audio: String, start: Double, end: Double) =
        MediaOverlayClip(Url("ch1.xhtml")!!, fragment, Url(audio)!!, start, end)

    @Test
    fun `a sentence across two audio files is found at its first clip`() {
        val clips = listOf(
            clip("s1", "a.mp3", 0.0, 5.0),
            clip("s2", "a.mp3", 5.0, 9.0),
            clip("s2", "b.mp3", 0.0, 2.0),
            clip("s3", "b.mp3", 2.0, 6.0),
        )
        val found = firstClipForFragment(clips, "s2")
        assertEquals(Url("a.mp3")!!, found?.audioHref)
        assertEquals(5.0, found?.startTime)
    }

    @Test
    fun `an unknown or missing fragment finds no clip`() {
        assertNull(firstClipForFragment(listOf(clip("s1", "a.mp3", 0.0, 1.0)), "zz"))
        assertNull(firstClipForFragment(listOf(clip("s1", "a.mp3", 0.0, 1.0)), null))
    }
}
