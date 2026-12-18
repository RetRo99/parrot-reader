package com.retro99.reader.ui.playback

import androidx.media3.common.Player
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The service's STATE_ENDED guard (round 4 item b), pinned in round 5: an ENDED event completes narration's chapter only
 * while the player is still ended when the event arrives.
 */
class NarrationChapterEndTest {

    /** Narration's chapter completions for a run of (event state, player's state when the event arrives). */
    private fun completions(vararg events: Pair<Int, Int>): Int =
        events.count { (event, now) -> event == Player.STATE_ENDED && narrationChapterEndCounts(isNarration = true, stateNow = now) }

    @Test
    fun `a real end then a later seek completes the chapter once`() {
        val count = completions(
            Player.STATE_READY to Player.STATE_READY,
            Player.STATE_ENDED to Player.STATE_ENDED, // the chapter's audio ran out
            Player.STATE_BUFFERING to Player.STATE_BUFFERING, // the person seeks back afterwards
            Player.STATE_READY to Player.STATE_READY,
        )
        assertEquals(1, count)
    }

    @Test
    fun `an ENDED a seek already overtook does not complete the chapter`() {
        // Start past the file's end: ENDED queued, the repair seek ran before it arrived.
        assertEquals(0, completions(Player.STATE_ENDED to Player.STATE_BUFFERING))
    }

    @Test
    fun `read-aloud's end is not narration's chapter end`() {
        assertEquals(false, narrationChapterEndCounts(isNarration = false, stateNow = Player.STATE_ENDED))
    }
}
