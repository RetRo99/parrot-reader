package com.retro99.parrot.navigation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-NEW-setup-open-1: a book opened from another app during setup is taken by setup, after it by Home. */
class BookOpenedDuringSetupTest {
    @Test
    fun `setup's screens take a book opened from another app`() {
        assertTrue(listOf(RootDestination.Onboarding).setupShowing())
        assertTrue(listOf(RootDestination.Onboarding, RootDestination.SetupSource("dropbox")).setupShowing())
    }

    @Test
    fun `the library and the launch screen leave it to Home`() {
        assertFalse(listOf(RootDestination.Home).setupShowing())
        assertFalse(listOf(RootDestination.Splash).setupShowing())
        assertFalse(listOf(RootDestination.Home, RootDestination.CloudAccount(false)).setupShowing())
    }
}
