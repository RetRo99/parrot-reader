package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.media.MediaOverlayClip
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A skip that lands inside the sentence playing now (a skip back clamped at 0, a sentence over 10 s) takes no mark. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SameSentenceSkipTest {

    @Test
    fun `a skip inside the sentence playing now stays in it`() {
        val audio = Url("audio/ch1.mp3")!!
        val longSentence = MediaOverlayClip(Url("ch1.xhtml")!!, "s1", audio, startTime = 0.0, endTime = 14.0)

        assertTrue(longSentence.holds(audio, 0L))
        assertTrue(longSentence.holds(audio, 12_000L))
        assertFalse(longSentence.holds(audio, 14_000L))
        assertFalse(longSentence.holds(Url("audio/ch2.mp3"), 12_000L))
    }
}
