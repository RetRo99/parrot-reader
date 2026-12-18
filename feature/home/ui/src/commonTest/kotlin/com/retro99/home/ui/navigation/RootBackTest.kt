package com.retro99.home.ui.navigation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0910: Back on the Home root, right after Listen, left the app and the voice still started. */
class RootBackTest {
    @Test
    fun `a Listen that still loads turns the root Back handler on`() {
        assertTrue(rootBackEnabled(stackSize = 1, hasBackDestination = false, listenLoading = true))
    }

    @Test
    fun `with no Listen the root Back handler stays tied to a tab step back`() {
        assertFalse(rootBackEnabled(stackSize = 1, hasBackDestination = false, listenLoading = false))
        assertTrue(rootBackEnabled(stackSize = 1, hasBackDestination = true, listenLoading = false))
        assertFalse(rootBackEnabled(stackSize = 2, hasBackDestination = true, listenLoading = false))
    }
}
