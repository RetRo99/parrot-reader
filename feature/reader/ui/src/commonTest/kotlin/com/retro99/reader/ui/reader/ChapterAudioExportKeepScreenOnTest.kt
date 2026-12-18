package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.Path.Companion.toPath

class ChapterAudioExportKeepScreenOnTest {
    private val rendering = ChapterAudioExportState.Rendering("Chapter 1", "Heart")

    @Test fun `the screen stays on while the export renders and the offer is kept`() {
        assertTrue(exportKeepsScreenOn(rendering, chosen = true))
    }

    @Test fun `the screen is not held when the person turned the offer off`() {
        assertFalse(exportKeepsScreenOn(rendering, chosen = false))
    }

    @Test fun `the screen is released when the export ends or fails`() {
        assertFalse(exportKeepsScreenOn(ChapterAudioExportState.Ready("t", "/x.m4a".toPath()), chosen = true))
        assertFalse(exportKeepsScreenOn(ChapterAudioExportState.Failed, chosen = true))
    }
}
