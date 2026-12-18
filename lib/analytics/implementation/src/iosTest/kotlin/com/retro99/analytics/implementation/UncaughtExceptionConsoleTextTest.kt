package com.retro99.analytics.implementation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UncaughtExceptionConsoleTextTest {
    private val failure = IllegalStateException("The Lantern Ferry by Zed Q. Writer")

    @Test
    fun aReleaseBuildNeverPrintsTheMessage() {
        val text = uncaughtExceptionConsoleText(failure, debug = false)
        assertFalse("Lantern" in text || "Zed" in text, text)
        assertTrue("IllegalStateException" in text, text)
    }

    @Test
    fun aDebugBuildPrintsTheWholeStackWithItsMessage() {
        assertTrue("The Lantern Ferry" in uncaughtExceptionConsoleText(failure, debug = true))
    }
}
