package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0882: a Play press before read aloud is set up after a cold start must not be lost, nor start reading later by itself. */
class EarlyPlayPressTest {

    private val voice = ListenSource.DEVICE_VOICE

    @Test
    fun `a press before the setup is kept and starts reading when the setup is done`() {
        val press = EarlyPlayPress()

        press.pressed(voice, nowMs = 100)

        assertTrue(press.setUp(voice, nowMs = 1_100))
    }

    @Test
    fun `a press that was started is not started again by a later setup`() {
        val press = EarlyPlayPress()
        press.pressed(voice, nowMs = 100)
        press.setUp(voice, nowMs = 1_100)

        assertFalse(press.setUp(voice, nowMs = 1_200))
    }

    @Test
    fun `no press means nothing starts when the setup is done`() {
        assertFalse(EarlyPlayPress().setUp(voice, nowMs = 1_000))
    }

    @Test
    fun `impatient repeated presses still start once`() {
        val press = EarlyPlayPress()
        press.pressed(voice, nowMs = 100)
        press.pressed(voice, nowMs = 400)

        assertTrue(press.setUp(voice, nowMs = 1_100))
        assertFalse(press.setUp(voice, nowMs = 1_200))
    }

    @Test
    fun `a setup after the limit starts nothing`() {
        val press = EarlyPlayPress(limitMs = 5_000, setupStartedAtMs = 100)
        press.pressed(voice, nowMs = 100)

        assertFalse(press.setUp(voice, nowMs = 100 + 5_001), "a press from minutes ago started reading")
    }

    @Test
    fun `a setup just inside the limit still starts`() {
        val press = EarlyPlayPress(limitMs = 5_000, setupStartedAtMs = 100)
        press.pressed(voice, nowMs = 100)

        assertTrue(press.setUp(voice, nowMs = 100 + 5_000))
    }

    @Test
    fun `a setup that came too late leaves nothing for the next one`() {
        val press = EarlyPlayPress(limitMs = 5_000, setupStartedAtMs = 100)
        press.pressed(voice, nowMs = 100)
        press.setUp(voice, nowMs = 60_000)

        assertFalse(press.setUp(voice, nowMs = 60_100))
    }

    @Test
    fun `a cleared press starts nothing`() {
        val press = EarlyPlayPress()
        press.pressed(voice, nowMs = 100)

        press.clear()

        assertFalse(press.setUp(voice, nowMs = 200))
    }

    @Test
    fun `a press for one source does not start the other`() {
        val press = EarlyPlayPress()
        press.pressed(voice, nowMs = 100)

        assertFalse(press.setUp(ListenSource.NARRATION, nowMs = 200))
        assertFalse(press.setUp(voice, nowMs = 300), "the press outlived the change of source")
    }

    @Test
    fun `the limit is short of a minute and long enough for a slow phone`() {
        assertTrue(EARLY_PLAY_LIMIT_MS in 3_000..30_000, "limit $EARLY_PLAY_LIMIT_MS ms")
    }

    @Test
    fun `a slow setup that finishes long after the press still starts it`() {
        val press = EarlyPlayPress()
        press.pressed(voice, nowMs = 300)

        assertTrue(press.setUp(voice, nowMs = 12_300), "a setup of 12 s on a slow phone lost the press")
    }

    @Test
    fun `the limit counts from the start of the setup and not from the press`() {
        val press = EarlyPlayPress(limitMs = 5_000, setupStartedAtMs = 10_000)
        press.pressed(voice, nowMs = 10_100)

        assertTrue(press.setUp(voice, nowMs = 15_000))

        val late = EarlyPlayPress(limitMs = 5_000, setupStartedAtMs = 10_000)
        late.pressed(voice, nowMs = 14_900) // a press near the end of the limit
        assertFalse(late.setUp(voice, nowMs = 15_001), "a setup past the limit from its own start still fired")
    }

    @Test
    fun `a setup that never finishes starts nothing when it finally does`() {
        val press = EarlyPlayPress()
        press.pressed(voice, nowMs = 300)

        assertFalse(press.setUp(voice, nowMs = 10 * 60_000L), "a press from ten minutes ago started reading")
    }
}
