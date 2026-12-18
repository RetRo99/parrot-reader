package com.retro99.catalogue.ui.sources

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-2380: at a narrow width the Downloads button leaves the title bar, so "Get books" is never cut. */
class DownloadsUnderTitleTest {
    @Test
    fun `a 320 dp window puts Downloads under the title`() {
        assertTrue(downloadsUnderTitle(fontScale = 1f, width = 320.dp))
    }

    @Test
    fun `large text puts Downloads under the title at any width`() {
        assertTrue(downloadsUnderTitle(fontScale = 1.5f, width = 800.dp))
    }

    @Test
    fun `a normal phone keeps Downloads beside the title`() {
        assertFalse(downloadsUnderTitle(fontScale = 1f, width = 360.dp))
        assertFalse(downloadsUnderTitle(fontScale = 1f, width = 411.dp))
    }
}
