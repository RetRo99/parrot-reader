package com.retro99.settings.ui


import androidx.compose.runtime.CompositionLocalProvider
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.testing.captureGallery
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.server.ServerType
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.settings.ui.servers.BulkCloudPending
import com.retro99.settings.ui.servers.BulkSignOutAccount
import com.retro99.settings.ui.servers.CatalogueSignOutEverythingDialog
import com.retro99.settings.ui.kosync.KosyncSettingsContent
import com.retro99.settings.ui.kosync.KosyncSettingsViewState
import com.retro99.settings.ui.servers.DownloadsNotKeptDialog
import com.retro99.settings.ui.servers.ServerSignOutDialog
import com.retro99.settings.ui.servers.UnreachableServerDialog
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UiGalleryTest {

    @Test
    fun readerSettings() = captureGallery("175") {
        SettingsScreenContent(
            viewState = SettingsViewState(), intentDispatcher = IntentDispatcher {},
            onClose = {}, preview = { _, _, _ -> }, showTitle = true, pageTitle = "Reader settings", onImportFont = {},
        )
    }

    @Test
    fun signOutOfEverything() = captureGallery("190") {
        CompositionLocalProvider(LocalCloudBookStorageEnabled provides true) {
            CatalogueSignOutEverythingDialog(
                hasCatalogue = true,
                accounts = listOf(
                    BulkSignOutAccount("Parrot Cloud", ServerType.ParrotCloud, "reader@example.org"),
                    BulkSignOutAccount("Audiobookshelf", ServerType.Audiobookshelf),
                ),
                keptIntegrations = listOf("Readwise", "Hardcover"),
                pending = BulkCloudPending("parrot", CloudPendingChanges(uploadableByKind = mapOf(CloudPendingChangeKind.BOOKS to 3))),
                onConfirm = {}, onDismiss = {},
            )
        }
    }

    @Test
    fun removeCustomFont() = captureGallery("178") {
        RemoveReaderFontDialog("Literata", {}, {})
    }

    @Test
    fun unreachableServer() = captureGallery("183") {
        UnreachableServerDialog({}, {})
    }

    @Test
    fun removeServerWithDownloads() = captureGallery("184") {
        DownloadsNotKeptDialog("Storyteller", listOf("Pride and Prejudice", "Emma"), {}, {})
    }

    @Test
    fun signOutOfServer() = captureGallery("188") {
        ServerSignOutDialog("Storyteller", "books.example.org", {}, {})
    }

    @Test
    fun createKosyncAccount() = captureGallery("193") {
        KosyncSettingsContent(
            state = KosyncSettingsViewState(loaded = true, username = "reader", address = "https://sync.example.org", confirmCreate = true),
            web = false, nowMillis = 1_000_000L, onIntent = {}, onBack = {}, connectorUrl = null,
        )
    }
}
