package com.retro99.server.kosync

import kotlin.test.Test
import kotlin.test.assertEquals

/** The app on a phone talks to the server itself: a black-hole NAS is cut at 10 s (R5). */
class KosyncPlatformTimeoutsTest {
    @Test
    fun `the app uses the short bound`() {
        assertEquals(KosyncTimeouts.Default, kosyncPlatformTimeouts)
    }
}
