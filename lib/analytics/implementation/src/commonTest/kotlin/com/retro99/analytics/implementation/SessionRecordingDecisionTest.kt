package com.retro99.analytics.implementation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionRecordingDecisionTest {
    @Test
    fun `records on a real android phone`() {
        assertTrue(recordsSessions("android", isInternal = false))
    }

    // Owner, 2026-11-18 (round 3): web replay is off. A Compose canvas records as an empty canvas, and remote config
    // (which a recording needs) would let the server switch capture on.
    @Test
    fun `stays off on the web whatever the host`() {
        assertFalse(recordsSessions("web", isInternal = false))
        assertFalse(recordsSessions("web", isInternal = true))
    }

    @Test
    fun `stays off on emulators and debug builds and localhost`() {
        assertFalse(recordsSessions("android", isInternal = true))
    }

    @Test
    fun `stays off on iphone`() {
        assertFalse(recordsSessions("ios", isInternal = false))
        assertFalse(recordsSessions("ios", isInternal = true))
    }

    // Wireframes read only Android Views: a Compose screen came out as bare rectangles, and the noSessionReplay masks do nothing there.
    @Test
    fun `android replay is screenshot mode with logcat and network capture off`() {
        val policy = ReplayPolicy()
        assertTrue(policy.screenshot)
        assertFalse(policy.captureLogcat)
        assertFalse(policy.captureNetwork)
    }

    // Owner, 2026-11-18, replacing the 2026-11-15 "rest still visible": in Compose the SDK masks a Text only by the
    // text switch (it blanks every Text, book titles and notes on Home included) and an image by the image switch
    // (every cover). A recording shows layout, taps and menus, never what someone reads or wrote.
    @Test
    fun `android replay masks all text and all images`() {
        val policy = ReplayPolicy()
        assertTrue(policy.maskAllTextInputs)
        assertTrue(policy.maskAllImages)
    }
}
