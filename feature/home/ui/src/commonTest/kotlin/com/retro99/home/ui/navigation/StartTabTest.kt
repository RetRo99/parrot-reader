package com.retro99.home.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0656: which tab the app opens on, from the last tab and how long the app was away. */
class StartTabTest {
    private val hour = 60L * 60 * 1000
    private val left = 1_000_000_000L

    @Test
    fun `nothing saved opens Home`() {
        assertEquals(HomeTab.Home, startTabFor(null, null, left))
        assertEquals(HomeTab.Home, startTabFor(null, left, left + hour))
    }

    @Test
    fun `a saved tab with no time away is opened as it was`() {
        assertEquals(HomeTab.Saved, startTabFor("Saved", null, left))
    }

    @Test
    fun `away a short while keeps the last tab`() {
        assertEquals(HomeTab.You, startTabFor("You", left, left + 11 * hour + 59 * 60_000L))
        assertEquals(HomeTab.Library, startTabFor("Library", left, left))
    }

    @Test
    fun `away exactly 12 hours starts on Home`() {
        assertEquals(HomeTab.Home, startTabFor("Saved", left, left + 12 * hour))
    }

    @Test
    fun `away longer than 12 hours starts on Home`() {
        assertEquals(HomeTab.Home, startTabFor("Library", left, left + 40 * hour))
    }

    @Test
    fun `a clock that moved backwards keeps the last tab`() {
        assertEquals(HomeTab.Saved, startTabFor("Saved", left, left - 30 * hour))
    }

    @Test
    fun `an unknown saved name starts on Home`() {
        assertEquals(HomeTab.Home, startTabFor("Nope", left, left + hour))
    }

    // Warm resume (QA-BUG-0656, round 3): the same 12-hour rule when the app comes back to the front.

    @Test
    fun `a warm resume after 12 hours or more goes to Home`() {
        assertEquals(HomeTab.Home, tabOnWarmResume(HomeTab.Library, inReader = false, leftAtMillis = left, nowMillis = left + 12 * hour))
        assertEquals(HomeTab.Home, tabOnWarmResume(HomeTab.Saved, inReader = false, leftAtMillis = left, nowMillis = left + 30 * hour))
    }

    @Test
    fun `a warm resume after a shorter time keeps the tab`() {
        assertEquals(HomeTab.Library, tabOnWarmResume(HomeTab.Library, inReader = false, leftAtMillis = left, nowMillis = left + 11 * hour))
    }

    @Test
    fun `a warm resume with no leave time or a backward clock keeps the tab`() {
        assertEquals(HomeTab.You, tabOnWarmResume(HomeTab.You, inReader = false, leftAtMillis = null, nowMillis = left + 40 * hour))
        assertEquals(HomeTab.You, tabOnWarmResume(HomeTab.You, inReader = false, leftAtMillis = left, nowMillis = left - 40 * hour))
    }

    @Test
    fun `a warm resume never takes the reader away from a book`() {
        assertEquals(HomeTab.Library, tabOnWarmResume(HomeTab.Library, inReader = true, leftAtMillis = left, nowMillis = left + 40 * hour))
    }

    @Test
    fun `a pending Phone files request opens the Library whatever was saved or how long away`() {
        assertEquals(HomeTab.Library, startTabFor(null, null, left, openPhoneFiles = true))
        assertEquals(HomeTab.Library, startTabFor("You", left, left + 40 * hour, openPhoneFiles = true))
    }

    // QA-BUG-2661: "Open my library" at the end of setup lands on Home (with the tip cards), whatever tab was saved.
    @Test
    fun `arriving from setup starts on Home whatever tab was saved`() {
        assertEquals(HomeTab.Home, startTabFor("Library", left, left, afterSetup = true))
        assertEquals(HomeTab.Home, startTabFor("You", null, left, afterSetup = true))
    }

    // setup-r2: "Go to my library" at the end of setup lands on the Library tab, whatever tab was saved.
    @Test
    fun `go to my library at the end of setup starts on the Library`() {
        assertEquals(HomeTab.Library, startTabFor("You", null, left, afterSetup = true, openLibrary = true))
        assertEquals(HomeTab.Library, startTabFor(null, left, left, afterSetup = true, openLibrary = true))
    }
}
