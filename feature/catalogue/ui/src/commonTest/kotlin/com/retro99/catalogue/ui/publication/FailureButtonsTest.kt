package com.retro99.catalogue.ui.publication

import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.AcquisitionState
import com.retro99.catalogue.ui.downloads.downloadFixture
import kotlin.test.Test
import kotlin.test.assertEquals

class FailureButtonsTest {
    private val blocked = downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.Connection))
    private val store = "https://chromewebstore.google.com/detail/parrot"

    @Test fun aDownloadTheBrowserBlockedLeadsWithGetParrotConnectorThenRetry() {
        assertEquals(listOf(FailureButton.GetConnector, FailureButton.Retry), failureButtons(blocked, downloadBlocked = true, storeUrl = store))
    }

    @Test fun withTheConnectorOrInTheAppsRetryIsTheOnlyButton() {
        assertEquals(listOf(FailureButton.Retry), failureButtons(blocked, downloadBlocked = false, storeUrl = null))
    }

    @Test fun aBrowserWithNoConnectorListingKeepsRetry() {
        assertEquals(listOf(FailureButton.Retry), failureButtons(blocked, downloadBlocked = true, storeUrl = null))
    }

    @Test fun otherFailuresKeepTheirOneButton() {
        val cases = mapOf(
            AcquisitionState.Interrupted to FailureButton.StartAgain,
            AcquisitionState.Failed(AcquisitionFailureReason.SignIn) to FailureButton.SignIn,
            AcquisitionState.Failed(AcquisitionFailureReason.TooLarge) to FailureButton.Dismiss,
            AcquisitionState.Failed(AcquisitionFailureReason.ConversionTooLarge) to FailureButton.Dismiss,
            AcquisitionState.Failed(AcquisitionFailureReason.Storage) to FailureButton.Retry,
        )
        cases.forEach { (state, button) -> assertEquals(listOf(button), failureButtons(downloadFixture(state), downloadBlocked = true, storeUrl = store), "$state") }
    }
}
