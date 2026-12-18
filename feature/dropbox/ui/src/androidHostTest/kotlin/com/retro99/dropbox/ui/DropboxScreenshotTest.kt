package com.retro99.dropbox.ui

import com.retro99.base.ui.testing.Shot
import com.retro99.server.dropbox.DropboxFolder
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Dropbox screens (design/DROPBOX_LIBRARY_DESIGN.md). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DropboxScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.PhoneDay, Shot.PhoneLandNight, Shot.TabletNight, Shot.DesktopNight)
            .map { arrayOf<Any>(it) }

        private fun status(phase: DropboxPhase = DropboxPhase.Idle, path: String? = "/Books", count: Int = 128, last: Long = 1L) =
            DropboxStatus("Books", path, count, last, phase)

        private val folders = listOf(DropboxFolder("Books", "/Books"), DropboxFolder("Documents", "/Documents"), DropboxFolder("Photos", "/Photos"))
    }

    private fun connect(name: String, step: DropboxConnectStep, other: Boolean = false) = shot.capture(name) {
        DropboxConnectContent(DropboxConnectState(step, other), {}, {}, {}, {}, {}, {})
    }

    private fun picker(name: String, state: DropboxPickerState) = shot.capture(name) {
        DropboxPickerContent(state, {}, {}, {}, {}, {}, {})
    }

    private fun detail(name: String, status: DropboxStatus) = shot.capture(name) {
        DropboxServerDetailContent(status, {}, {}, {}, {}, {})
    }

    private fun card(name: String, status: DropboxStatus) = shot.capture(name, page = false) { DropboxShelfCard(status, {}, {}) }

    @Test fun connectExplain() = connect("DropboxConnectExplain", DropboxConnectStep.Explain)
    @Test fun connectWaiting() = connect("DropboxConnectWaiting", DropboxConnectStep.Waiting)
    @Test fun connectRefused() = connect("DropboxConnectRefused", DropboxConnectStep.Refused)
    @Test fun connectTimedOut() = connect("DropboxConnectTimedOut", DropboxConnectStep.TimedOut)
    @Test fun connectOffline() = connect("DropboxConnectOffline", DropboxConnectStep.Offline)
    @Test fun connectFailed() = connect("DropboxConnectFailed", DropboxConnectStep.Failed)
    @Test fun connectOtherAccount() = connect("DropboxConnectOtherAccount", DropboxConnectStep.Explain, other = true)

    private fun crumbs(vararg names: String) = names.fold(emptyList<DropboxCrumb>()) { acc, n -> acc + DropboxCrumb(n, acc.joinToString("") { "/" + it.name } + "/" + n) }

    @Test fun pickerRoot() = picker("DropboxPickerRoot", DropboxPickerState(emptyList(), DropboxPickerListing.Loaded(folders)))
    @Test fun pickerSub() = picker("DropboxPickerSub", DropboxPickerState(crumbs("Books"), DropboxPickerListing.Loaded(folders.take(2))))
    @Test fun pickerDeep() = picker(
        "DropboxPickerDeep",
        DropboxPickerState(crumbs("Books", "Documents", "Photos", "Books", "Documents"), DropboxPickerListing.Loaded(folders.take(2))),
    )
    @Test fun pickerLongName() = picker(
        "DropboxPickerLongName",
        DropboxPickerState(
            crumbs("Books"),
            DropboxPickerListing.Loaded(listOf(DropboxFolder("Documents Photos Books Documents Photos Books Documents Photos", "/Books/Long"), folders[2])),
        ),
    )
    @Test fun pickerEmpty() = picker("DropboxPickerEmpty", DropboxPickerState(emptyList(), DropboxPickerListing.Loaded(emptyList())))
    @Test fun pickerEmptyFolder() = picker("DropboxPickerEmptyFolder", DropboxPickerState(crumbs("Books", "Documents"), DropboxPickerListing.Loaded(emptyList())))
    @Test fun pickerLoading() = picker("DropboxPickerLoading", DropboxPickerState(emptyList(), DropboxPickerListing.Loading))
    @Test fun pickerLoadingFolder() = picker("DropboxPickerLoadingFolder", DropboxPickerState(crumbs("Books"), DropboxPickerListing.Loading))
    @Test fun pickerError() = picker("DropboxPickerError", DropboxPickerState(crumbs("Books"), DropboxPickerListing.Failed))
    @Test fun pickerReconnect() = picker("DropboxPickerReconnect", DropboxPickerState(crumbs("Books"), DropboxPickerListing.Reconnect))

    @Test fun detailConnected() = detail("DropboxDetailConnected", status())
    @Test fun detailScanning() = detail("DropboxDetailScanning", status(DropboxPhase.Scanning(40)))
    @Test fun detailOffline() = detail("DropboxDetailOffline", status(DropboxPhase.Paused))
    @Test fun detailReconnect() = detail("DropboxDetailReconnect", status(DropboxPhase.Reconnect))
    @Test fun detailFolderGone() = detail("DropboxDetailFolderGone", status(DropboxPhase.FolderGone))
    @Test fun detailTeamLimit() = detail("DropboxDetailTeamLimit", status(DropboxPhase.TeamLimit))
    @Test fun detailNoFolder() = detail("DropboxDetailNoFolder", status(path = null, count = 0, last = 0))

    @Test fun shelfScanning() = card("DropboxShelfScanning", status(DropboxPhase.Scanning(40)))
    @Test fun shelfPaused() = card("DropboxShelfPaused", status(DropboxPhase.Paused))
    @Test fun shelfNone() = card("DropboxShelfNone", status(count = 0))
    @Test fun shelfReconnect() = card("DropboxShelfReconnect", status(DropboxPhase.Reconnect))
    @Test fun shelfFolderGone() = card("DropboxShelfFolderGone", status(DropboxPhase.FolderGone))
    @Test fun shelfNoFolder() = card("DropboxShelfNoFolder", status(path = null, count = 0, last = 0))
    @Test fun shelfSlow() = card("DropboxShelfSlow", status(DropboxPhase.Slow))

    @Test fun emptyShelfCard() = shot.capture("DropboxEmptyShelfCard", page = false) { DropboxEmptyShelfCard({}) }
}
