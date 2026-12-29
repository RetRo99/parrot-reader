package com.retro99.catalogue.ui.downloads

import com.retro99.catalogue.domain.*
import kotlin.test.*

internal fun downloadFixture(state: AcquisitionState, id: String = "request", completedAt: Long? = null) = CatalogueAcquisition(
    id, "source", "book", "file", null, "Title", "Author", null, "Catalogue", state, 0,
    1_200_000, 500_000, null, null, if (state == AcquisitionState.Done) "library" else null,
    0, 0, completedAt, 0,
)

class DownloadsModelsTest {
    @Test fun everyStateHasExactlyItsAllowedAction() {
        val expected = mapOf(
            AcquisitionState.Waiting to DownloadAction.Cancel,
            AcquisitionState.Downloading to DownloadAction.Cancel,
            AcquisitionState.Checking to null,
            AcquisitionState.Adding to null,
            AcquisitionState.Done to DownloadAction.Open,
            AcquisitionState.Interrupted to DownloadAction.StartAgain,
        ) + AcquisitionFailureReason.entries.associate { reason ->
            AcquisitionState.Failed(reason) to when (reason) {
                AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.ConversionTooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected -> DownloadAction.Dismiss
                AcquisitionFailureReason.SignIn -> DownloadAction.SignIn
                else -> DownloadAction.Retry
            }
        }
        expected.forEach { (state, action) -> assertEquals(action, downloadsRows(listOf(downloadFixture(state))).single().action, state.toString()) }
    }

    @Test fun onlyFirstFailureIsFilledEvenWhenItIsDismiss() {
        val rows = downloadsRows(listOf(downloadFixture(AcquisitionState.Done), downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.Invalid), "a"), downloadFixture(AcquisitionState.Interrupted, "b")))
        assertEquals(listOf("a" to true, "b" to false, "request" to false), rows.map { it.acquisition.requestId to it.filled })
    }

    @Test fun downloadsListNeedsYouFirstThenInProgressThenFinishedKeepingQueueOrderInside() {
        val rows = downloadsRows(listOf(
            downloadFixture(AcquisitionState.Done, "done1"), downloadFixture(AcquisitionState.Waiting, "wait"),
            downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.Connection), "fail"),
            downloadFixture(AcquisitionState.Downloading, "run"), downloadFixture(AcquisitionState.Adding, "add"),
            downloadFixture(AcquisitionState.Interrupted, "stopped"), downloadFixture(AcquisitionState.Done, "done2"),
        ))
        assertEquals(listOf("fail", "stopped", "wait", "run", "add", "done1", "done2"), rows.map { it.acquisition.requestId })
        assertEquals(
            listOf(DownloadGroup.NeedsYou, DownloadGroup.NeedsYou, DownloadGroup.InProgress, DownloadGroup.InProgress, DownloadGroup.InProgress, DownloadGroup.Finished, DownloadGroup.Finished),
            rows.map { downloadGroup(it.acquisition.state) },
        )
    }

    @Test fun failuresWithAnotherActionCanAlsoBeDismissed() {
        val dismissible = listOf(AcquisitionState.Interrupted) + AcquisitionFailureReason.entries
            .filterNot { it in listOf(AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.ConversionTooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected) }
            .map { AcquisitionState.Failed(it) }
        dismissible.forEach { state -> assertTrue(downloadsRows(listOf(downloadFixture(state))).single().canDismiss, "$state") }
        listOf(AcquisitionState.Waiting, AcquisitionState.Downloading, AcquisitionState.Done, AcquisitionState.Failed(AcquisitionFailureReason.Invalid))
            .forEach { state -> assertFalse(downloadsRows(listOf(downloadFixture(state))).single().canDismiss, "$state") }
    }
}
