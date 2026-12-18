package com.retro99.opds.implementation.transport

import kotlin.test.Test
import kotlin.test.assertEquals

// QA-BUG-0140: "blocked by the browser" is only: online, another origin, an opaque fetch error, and the server answers no-cors.
class BrowserBlockTest {
    private val opaque = "TypeError: Failed to fetch"

    @Test
    fun corsBlockedIsBlocked() = assertEquals(true, isBlockedByBrowser(opaque, BrowserFacts(online = true, crossOrigin = true, answersWithoutCors = true)))

    @Test
    fun offlineIsNotBlocked() = assertEquals(false, isBlockedByBrowser(opaque, BrowserFacts(online = false, crossOrigin = true, answersWithoutCors = false)))

    @Test
    fun aServerThatIsDownIsNotBlocked() = assertEquals(false, isBlockedByBrowser(opaque, BrowserFacts(online = true, crossOrigin = true, answersWithoutCors = false)))

    @Test
    fun sameOriginAndOtherErrorsAreNotBlocked() {
        assertEquals(false, isBlockedByBrowser(opaque, BrowserFacts(online = true, crossOrigin = false, answersWithoutCors = true)))
        assertEquals(false, isBlockedByBrowser("Connection refused", BrowserFacts(online = true, crossOrigin = true, answersWithoutCors = true)))
        assertEquals(false, isBlockedByBrowser(opaque, null))
    }
}
