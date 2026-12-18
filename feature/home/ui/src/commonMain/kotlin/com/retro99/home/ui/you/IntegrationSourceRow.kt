package com.retro99.home.ui.you

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.retro99.base.ui.compose.*
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.signedInEmail
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.domain.readwise.ReadwiseSend
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncAccounts
import com.retro99.server.api.KosyncProblem
import com.retro99.settings.ui.sources.SyncSourceRow
import com.retro99.settings.ui.hardcover.HardcoverSettingsRow
import com.retro99.settings.ui.hardcover.rememberHardcoverRowStatus
import com.retro99.settings.ui.sources.SourceState
import com.retro99.settings.ui.sources.sourceStatusLine
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*

/** What a fixed integration row shows: its state, and who is connected when that is known. */
data class IntegrationSourceUi(val state: SourceState, val identity: String? = null)

fun cloudSourceState(auth: CloudAuthState, sync: SyncStatus): SourceState = when (auth) {
    CloudAuthState.RestoringSession -> SourceState.Loading
    CloudAuthState.SignedOut, is CloudAuthState.AwaitingEmailVerification -> SourceState.SignedOut
    is CloudAuthState.ReauthenticationRequired -> SourceState.SignedOut
    is CloudAuthState.RefreshUnavailable -> SourceState.Offline
    is CloudAuthState.SignedIn -> when (sync) {
        is SyncStatus.Running -> SourceState.Syncing
        is SyncStatus.Failed -> SourceState.Failed
        is SyncStatus.Offline -> SourceState.Offline
        SyncStatus.Disabled -> SourceState.Off
        else -> SourceState.Connected
    }
}

fun readwiseSourceState(local: ReadwiseLocal, send: ReadwiseSend): SourceState = when {
    !local.connected -> SourceState.NotSetUp
    local.expired -> SourceState.SignedOut
    send is ReadwiseSend.Sending -> SourceState.Syncing
    send is ReadwiseSend.Failed -> if (send.reason == ReadwiseSend.Reason.Offline) SourceState.Offline else SourceState.Failed
    else -> SourceState.Connected
}

fun kosyncSourceState(account: KosyncAccount?): SourceState = when {
    account == null -> SourceState.NotSetUp
    account.trouble == KosyncProblem.SavedLoginRefused -> SourceState.SignedOut
    !account.autoSync -> SourceState.Off
    account.trouble != null -> SourceState.Failed
    else -> SourceState.Connected
}

enum class SourceDestination { Cloud, Dropbox, Koreader, Readwise }

fun integrationSourceLine(key: String, ui: IntegrationSourceUi): StatusLineSpec<SourceDestination> = sourceStatusLine(
    ui.state, when (key) {
        "cloud" -> SourceDestination.Cloud
        "dropbox" -> SourceDestination.Dropbox
        "koreader" -> SourceDestination.Koreader
        "readwise" -> SourceDestination.Readwise
        else -> error("Unknown integration")
    }, ui.identity,
)

/** Fixed integrations in the same scrolling list as the configured library sources. */
@Composable
fun IntegrationSourceRow(
    key: String,
    onCloud: () -> Unit,
    onDropbox: () -> Unit,
    onKosync: () -> Unit,
    onReadwise: () -> Unit,
    onHardcover: () -> Unit = {},
) {
    if (key == "hardcover") {
        HardcoverSettingsRow(rememberHardcoverRowStatus(), onClick = onHardcover)
    } else {
        val ui = rememberIntegrationSource(key) ?: return
        IntegrationSourceRowContent(key, ui, onCloud, onDropbox, onKosync, onReadwise)
    }
}

@Composable
internal fun rememberIntegrationSource(key: String): IntegrationSourceUi? = when (key) {
    "cloud" -> {
        val accounts: CloudAccountRepository = koinInject()
        val sync: SyncRepository = koinInject()
        val auth by remember(accounts) { accounts.observeAuthState() }.collectAsState(CloudAuthState.RestoringSession)
        val status by remember(sync) { sync.observeStatus() }.collectAsState(SyncStatus.Disabled)
        IntegrationSourceUi(cloudSourceState(auth, status), auth.signedInEmail)
    }
    // A set-up Dropbox appears in the server part of Sync & sources.
    "dropbox" -> IntegrationSourceUi(SourceState.NotSetUp)
    "koreader" -> {
        val accounts: KosyncAccounts = koinInject()
        val account by remember(accounts) { accounts.observeAccount() }.collectAsState(null)
        IntegrationSourceUi(kosyncSourceState(account), account?.username)
    }
    "readwise" -> {
        val readwise: ReadwiseService = koinInject()
        val local by readwise.local.collectAsState()
        val send by readwise.send.collectAsState()
        IntegrationSourceUi(readwiseSourceState(local, send))
    }
    else -> null
}

@Composable
fun IntegrationSourceRowContent(
    key: String,
    ui: IntegrationSourceUi,
    onCloud: () -> Unit,
    onDropbox: () -> Unit,
    onKosync: () -> Unit,
    onReadwise: () -> Unit,
) {
    val title = when (key) {
        "cloud" -> stringResource(StringRes.cloud_account_title)
        "dropbox" -> "Dropbox"
        "koreader" -> stringResource(StringRes.kosync_title)
        else -> stringResource(StringRes.settings_readwise_title)
    }
    val open = when (key) { "cloud" -> onCloud; "dropbox" -> onDropbox; "koreader" -> onKosync; else -> onReadwise }
    val icon = when (key) {
        "cloud" -> Icons.Outlined.CloudQueue
        "dropbox" -> Icons.Outlined.FolderOpen
        "readwise" -> Icons.Outlined.FormatQuote
        else -> Icons.Outlined.Sync
    }
    SyncSourceRow(title, icon, integrationSourceLine(key, ui), open, Modifier.testTag("source-status-$key"))
}
