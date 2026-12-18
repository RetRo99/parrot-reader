package com.retro99.parrot.navigation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-2661: Home knows it was opened by "Open my library" at the end of setup, and by nothing else. */
class HomeAfterSetupTest {
    @Test
    fun `the end of setup is an arrival from setup`() =
        assertTrue(RootHomeEntry(1, sourceScreen = "onboarding", entryPoint = "open_library").afterSetup)

    @Test
    fun `an app launch or a sign-in is not`() {
        assertFalse(RootHomeEntry(1, sourceScreen = "splash", entryPoint = "app_launch").afterSetup)
        assertFalse(RootHomeEntry(1, sourceScreen = "login", entryPoint = "login_success").afterSetup)
    }

    @Test
    fun `go to my library is an arrival from setup that opens the Library tab and nothing else does`() {
        val entry = RootHomeEntry(1, sourceScreen = "onboarding", entryPoint = "go_to_library")
        assertTrue(entry.afterSetup)
        assertTrue(entry.openLibraryOnArrival)
        assertFalse(RootHomeEntry(1, sourceScreen = "onboarding", entryPoint = "open_library").openLibraryOnArrival)
        assertFalse(RootHomeEntry(1, sourceScreen = "onboarding", entryPoint = "start_reading").openLibraryOnArrival)
    }
}
