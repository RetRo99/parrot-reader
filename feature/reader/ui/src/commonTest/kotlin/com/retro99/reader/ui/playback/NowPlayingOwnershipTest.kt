package com.retro99.reader.ui.playback

import com.retro99.reader.ui.playback.NowPlayingOwnership.Owner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-1206: a teardown clears the shared lock screen only while it still owns it. */
class NowPlayingOwnershipTest {
    private val ownership = NowPlayingOwnership()

    @Test
    fun `read aloud sets and stops and the lock screen is cleared`() {
        ownership.claim(Owner.READ_ALOUD)

        assertTrue(ownership.release(Owner.READ_ALOUD))
    }

    @Test
    fun `read aloud sets then an audiobook sets and read aloud stopping does not clear`() {
        ownership.claim(Owner.READ_ALOUD)
        ownership.claim(Owner.AUDIOBOOK)

        assertFalse(ownership.release(Owner.READ_ALOUD))
        assertTrue(ownership.owns(Owner.AUDIOBOOK))
    }

    @Test
    fun `an audiobook stopping while read aloud owns does not clear read aloud`() {
        ownership.claim(Owner.AUDIOBOOK)
        ownership.claim(Owner.READ_ALOUD)

        assertFalse(ownership.release(Owner.AUDIOBOOK))
        assertTrue(ownership.owns(Owner.READ_ALOUD))
    }

    @Test
    fun `the audiobook still clears its own lock screen`() {
        ownership.claim(Owner.AUDIOBOOK)

        assertTrue(ownership.release(Owner.AUDIOBOOK))
        assertFalse(ownership.release(Owner.AUDIOBOOK))
    }

    @Test
    fun `handing back runs the other player's resume and not the one that cleared`() {
        val resumed = mutableListOf<Owner>()
        ownership.onRegain(Owner.AUDIOBOOK) { resumed += Owner.AUDIOBOOK }
        ownership.onRegain(Owner.READ_ALOUD) { resumed += Owner.READ_ALOUD }

        ownership.handBack(Owner.READ_ALOUD)

        assertEquals(listOf(Owner.AUDIOBOOK), resumed)
    }

    @Test
    fun `the audio session counts as used by another only while that other uses it`() {
        assertFalse(ownership.sessionUsedByOther(Owner.AUDIOBOOK))

        ownership.beginSessionUse(Owner.READ_ALOUD)
        assertTrue(ownership.sessionUsedByOther(Owner.AUDIOBOOK))
        assertFalse(ownership.sessionUsedByOther(Owner.READ_ALOUD))

        ownership.endSessionUse(Owner.READ_ALOUD)
        assertFalse(ownership.sessionUsedByOther(Owner.AUDIOBOOK))
    }
}
