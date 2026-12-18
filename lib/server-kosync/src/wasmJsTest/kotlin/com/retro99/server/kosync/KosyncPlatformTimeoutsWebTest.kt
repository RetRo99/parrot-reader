package com.retro99.server.kosync

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * R8: in a browser the first request to a new server waits, inside that request, for the person to answer Parrot Connector's
 * "Let Parrot reach this server?" window. 10 s ended the sign in while the window was still open.
 */
class KosyncPlatformTimeoutsWebTest {
    @Test
    fun `a request outlasts the Connector's approval window`() {
        assertTrue(kosyncPlatformTimeouts.requestMillis >= 30_000L, "$kosyncPlatformTimeouts")
    }
}
