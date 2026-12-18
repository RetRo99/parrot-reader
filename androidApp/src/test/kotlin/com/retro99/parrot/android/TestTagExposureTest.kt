package com.retro99.parrot.android

import android.content.pm.ApplicationInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestTagExposureTest {
    @Test
    fun `only a debuggable build exposes test tags`() {
        assertTrue(exposesTestTags(ApplicationInfo.FLAG_DEBUGGABLE))
        assertFalse(exposesTestTags(0))
        assertFalse(exposesTestTags(ApplicationInfo.FLAG_SYSTEM))
    }
}
