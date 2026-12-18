package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-1187: a voice row must not say "Not downloaded" while its pack is being set up. */
class UnavailableRowLabelTest {
    @Test fun `a pack that is downloading says downloading`() {
        assertEquals(UnavailableRowLabel.Downloading, PackUiState.Downloading(10, 5, 50).unavailableRowLabel)
    }

    @Test fun `a pack in neural setup says setting up`() {
        assertEquals(UnavailableRowLabel.SettingUp, PackUiState.Finishing.unavailableRowLabel)
    }

    @Test fun `packs that are not being set up say not downloaded`() {
        assertEquals(UnavailableRowLabel.NotDownloaded, PackUiState.NotDownloaded(50).unavailableRowLabel)
        assertEquals(UnavailableRowLabel.NotDownloaded, PackUiState.TermsRequired(50).unavailableRowLabel)
        assertEquals(UnavailableRowLabel.NotDownloaded, PackUiState.Failed().unavailableRowLabel)
        assertEquals(UnavailableRowLabel.NotDownloaded, PackUiState.Deleting.unavailableRowLabel)
    }
}
