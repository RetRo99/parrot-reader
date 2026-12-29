package com.retro99.settings.ui.servers

import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.server.ServerAddress
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NoEncryption
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import com.retro99.base.ui.compose.EmberSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.accountForSignOut
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.siteColumn
import com.retro99.base.ui.compose.offerToPageScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.settings.ui.sources.*
import com.retro99.base.ui.compose.StatusLine
import resources.translations.sources_group_libraries
import resources.translations.sources_group_sync
import resources.translations.sources_title
import com.retro99.dropbox.ui.DropboxServerDetail
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import com.retro99.translations.StringRes
import com.retro99.translations.PluralRes
import com.retro99.base.ui.platform.isWebPlatform
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.general_back
import resources.translations.servers_add
import resources.translations.servers_not_encrypted
import resources.translations.address_unreachable_body
import resources.translations.address_unreachable_save
import resources.translations.address_unreachable_title
import resources.translations.server_remove_not_deleted
import resources.translations.server_remove_not_kept_body
import resources.translations.server_remove_not_kept_body_web
import resources.translations.server_remove_not_kept_confirm
import resources.translations.server_remove_not_kept_title
import resources.translations.general_cancel
import resources.translations.servers_address_not_found
import resources.translations.servers_already_added
import resources.translations.settings_server_list_load_failed
import resources.translations.settings_server_operation_failed
import resources.translations.settings_server_keeping_progress
import resources.translations.settings_server_operation_retry
import resources.translations.catalogue_sign_out_everything
import resources.translations.cloud_account_title
import resources.translations.app_settings_try_again
import resources.translations.settings_signed_out_bulk
import resources.translations.settings_signed_out_catalogues
import resources.translations.settings_sign_out_failed
import resources.translations.settings_sign_out_stays_connected
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.clipFill

@Composable
fun ServerManagementScreen(
    onNavigateToLogin: (String?, Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    /** Parrot Cloud's own sign-out, with its check for changes not yet synced. */
    onSignOutOfParrotCloud: () -> Unit,
    stopPlaybackForServer: (String, DiagnosticContext) -> Unit,
    failedLoginServerIds: Set<String> = emptySet(),
    modifier: Modifier = Modifier,
    onBrowseCatalogue: (String) -> Unit = {},
    onCatalogueSettings: (String, Boolean) -> Unit = { _, _ -> },
    /** Reconnect (first id) or choose a folder (second id) for a Dropbox server. */
    onDropboxFlow: (reconnectServerId: String?, pickServerId: String?) -> Unit = { _, _ -> },
    /** An add found its server already in Parrot as this entry. */
    alreadyAddedServerId: String? = null,
    onAlreadyAddedServerShown: () -> Unit = {},
    /** Open this server's page at once (a row of Add books' Your sources). */
    openServerId: String? = null,
    onOpenServerShown: () -> Unit = {},
    /** False in wide web Settings' pane, which draws the heading and the way back itself. */
    showTitle: Boolean = true,
    sourceRow: @Composable (String) -> Unit = {},
    keptIntegrations: List<String> = emptyList(),
    viewModel: ServerManagementViewModel = koinViewModel {
        parametersOf(onNavigateToLogin, stopPlaybackForServer)
    },
) {
    val cloudSignOut: CloudBulkSignOut = koinInject()
    val cloudAuth by remember(cloudSignOut) { cloudSignOut.observeAuthState() }.collectAsState(CloudAuthState.RestoringSession)
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        LaunchedEffect(alreadyAddedServerId) {
            alreadyAddedServerId?.let { serverId ->
                intentDispatcher(ServerManagementIntent.ShowAlreadyAddedServer(serverId))
                onAlreadyAddedServerShown()
            }
        }
        ServerManagementScreenContent(
            openServerId = openServerId,
            onOpenServerShown = onOpenServerShown,
            viewState = viewState,
            intentDispatcher = intentDispatcher,
            failedLoginServerIds = failedLoginServerIds,
            onBack = onBack,
            onOpenSyncAndBackup = onOpenSyncAndBackup,
            onSignOutOfParrotCloud = onSignOutOfParrotCloud,
            modifier = modifier,
            onBrowseCatalogue = onBrowseCatalogue,
            onCatalogueSettings = onCatalogueSettings,
            onDropboxFlow = onDropboxFlow,
            showTitle = showTitle,
            sourceRow = sourceRow,
            keptIntegrations = keptIntegrations,
            cloudAuth = cloudAuth,
            readCloudChanges = cloudSignOut::read,
            syncCloudChanges = cloudSignOut::sync,
        )
    }
}

@Composable
fun ServerManagementScreenContent(
    viewState: ServerManagementViewState,
    intentDispatcher: IntentDispatcher<ServerManagementIntent>,
    failedLoginServerIds: Set<String>,
    onBack: () -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    onSignOutOfParrotCloud: () -> Unit,
    modifier: Modifier = Modifier,
    onBrowseCatalogue: (String) -> Unit = {},
    onCatalogueSettings: (String, Boolean) -> Unit = { _, _ -> },
    onDropboxFlow: (String?, String?) -> Unit = { _, _ -> },
    showTitle: Boolean = true,
    sourceRow: @Composable (String) -> Unit = {},
    openServerId: String? = null,
    onOpenServerShown: () -> Unit = {},
    keptIntegrations: List<String> = emptyList(),
    cloudAuth: CloudAuthState = CloudAuthState.SignedOut,
    readCloudChanges: suspend () -> BulkCloudPending = { BulkCloudPending() },
    syncCloudChanges: suspend (BulkCloudPending) -> BulkCloudPending = { it },
) {
    val colors = Ember.colors
    val snackbarHostState = remember { SnackbarHostState() }
    val failureMessage = stringResource(StringRes.settings_server_operation_failed)
    val retryLabel = stringResource(StringRes.settings_server_operation_retry)
    val alreadyAddedMessage = stringResource(StringRes.servers_already_added)
    val addressRejectedMessage = stringResource(StringRes.servers_address_not_found)
    var detailServerId by rememberSaveable { mutableStateOf<String?>(null) }
    // True when the server page was asked for from outside (Add books): Back from it then leaves this screen.
    var detailFromOutside by rememberSaveable { mutableStateOf(false) }
    val detailNav = ServerDetailNav(detailServerId, detailFromOutside)
    val closeDetail = {
        if (detailNav.backLeavesPage) {
            onBack()
        } else {
            detailServerId = null
            detailFromOutside = false
        }
    }
    val detailServer = detailServerFor(viewState.servers, detailServerId)
    LaunchedEffect(openServerId) {
        if (openServerId != null) {
            detailServerId = openServerId
            detailFromOutside = true
            onOpenServerShown()
        }
    }
    val affectedAccounts = authoritativeSignOutAccounts(cloudAuth, stringResource(StringRes.cloud_account_title), viewState.accountsToSignOut)
    val canSignOutEverything = affectedAccounts.isNotEmpty() || viewState.hasCatalogueAccountToSignOut
    var signOutEverything by remember(canSignOutEverything) { mutableStateOf(false) }
    val bulkSignOutFocus = remember { FocusRequester() }
    var returnBulkFocus by remember { mutableStateOf(false) }
    LaunchedEffect(signOutEverything) {
        if (!signOutEverything && returnBulkFocus) {
            returnBulkFocus = false
            if (canSignOutEverything) bulkSignOutFocus.requestFocus()
        }
    }

    LaunchedEffect(viewState.operationFailure) {
        if (viewState.operationFailure != null) {
            val result = snackbarHostState.showSnackbar(
                message = failureMessage,
                actionLabel = retryLabel,
                withDismissAction = true,
            )
            intentDispatcher(
                if (result == SnackbarResult.ActionPerformed) {
                    ServerManagementIntent.RetryFailedOperation
                } else {
                    ServerManagementIntent.DismissOperationFailure
                },
            )
        }
    }

    LaunchedEffect(viewState.alreadyAddedServerId) {
        val serverId = viewState.alreadyAddedServerId ?: return@LaunchedEffect
        // A duplicate address replaces the detail within the same visit.
        detailServerId = serverId
        try {
            snackbarHostState.showSnackbar(
                message = alreadyAddedMessage,
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
        } finally {
            intentDispatcher(ServerManagementIntent.AlreadyAddedServerShown)
        }
    }

    val downloadsNotDeletedMessage = stringResource(StringRes.server_remove_not_deleted)
    LaunchedEffect(viewState.downloadsNotDeleted) {
        if (!viewState.downloadsNotDeleted) return@LaunchedEffect
        try {
            snackbarHostState.showSnackbar(message = downloadsNotDeletedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        } finally {
            intentDispatcher(ServerManagementIntent.DownloadsNotDeletedShown)
        }
    }

    LaunchedEffect(viewState.addressRejectedServerId) {
        if (viewState.addressRejectedServerId == null) return@LaunchedEffect
        try {
            snackbarHostState.showSnackbar(message = addressRejectedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        } finally {
            intentDispatcher(ServerManagementIntent.AddressRejectionShown)
        }
    }

    if (viewState.addressUnreachable != null) {
        val dismiss = { intentDispatcher(ServerManagementIntent.DismissUnreachableAddress) }
        UnreachableServerDialog(dismiss) { intentDispatcher(ServerManagementIntent.ConfirmUnreachableAddress) }
    }

    viewState.notKeptDownloads?.let { notKept ->
        val serverName = viewState.servers.firstOrNull { it.server.id == notKept.serverId }?.server?.name.orEmpty()
        val keep = { intentDispatcher(ServerManagementIntent.OnKeepServer) }
        DownloadsNotKeptDialog(serverName, notKept.titles, keep) {
            intentDispatcher(ServerManagementIntent.OnRemoveAnyway(notKept.serverId, notKept.serverType))
        }
    }

    // A missing detail falls back to the list unless another effect has opened a different one.
    val missingDetailId = detailNav.serverId?.takeIf { detailServer == null && !viewState.isLoading }
    LaunchedEffect(missingDetailId) {
        if (missingDetailId != null && detailServerId == missingDetailId) {
            detailServerId = null
            detailFromOutside = false
        }
    }

    // Opened from Add books: no handler here, so system Back goes where the toolbar's does (the caller's Back).
    if (detailServer != null && !detailNav.backLeavesPage) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = { closeDetail() },
        )
    }

    Box(modifier = modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        if (detailServer != null && detailServer.server.type == ServerType.Dropbox) {
            DropboxServerDetail(
                serverId = detailServer.server.id,
                onBack = closeDetail,
                onReconnect = { onDropboxFlow(detailServer.server.id, null) },
                onChooseFolder = { onDropboxFlow(null, detailServer.server.id) },
            )
        } else if (detailServer != null) {
            ServerDetailScreen(
                serverWithStatus = detailServer,
                loginFailed = detailServer.server.id in failedLoginServerIds,
                unreachable = detailServer.server.id in viewState.unreachableServerIds,
                offline = detailServer.server.id in viewState.offlineServerIds,
                actionsEnabled = !viewState.isOperationInProgress,
                intentDispatcher = intentDispatcher,
                onOpenSyncAndBackup = onOpenSyncAndBackup,
                onSignOutOfParrotCloud = onSignOutOfParrotCloud,
                onBack = closeDetail,
            )
        } else {
            ServerListContent(
                viewState = viewState,
                failedLoginServerIds = failedLoginServerIds,
                intentDispatcher = intentDispatcher,
                onOpenDetails = { serverId -> detailServerId = serverId; detailFromOutside = false },
                onOpenSyncAndBackup = onOpenSyncAndBackup,
                onBack = onBack,
                onBrowseCatalogue = onBrowseCatalogue,
                onCatalogueSettings = onCatalogueSettings,
                onSignOutEverything = { signOutEverything = true },
                canSignOutEverything = canSignOutEverything,
                bulkSignOutFocus = bulkSignOutFocus,
                keptIntegrations = keptIntegrations,
                showTitle = showTitle,
                sourceRow = sourceRow,
            )
        }
        // Last, so a list that reaches the bottom is drawn under it (QA-BUG-0245).
        viewState.keepProgress?.let { progress ->
            Text(
                stringResource(StringRes.settings_server_keeping_progress, progress.done, progress.total),
                style = Ember.type.meta,
                color = colors.ink2,
                modifier = Modifier.align(Alignment.BottomCenter).background(colors.bg).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        EmberSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    if (signOutEverything) BulkSignOutPrompt(
        readCloudChanges = readCloudChanges,
        syncCloudChanges = syncCloudChanges,
        accounts = affectedAccounts,
        checkCloudOnOpen = cloudAuth == CloudAuthState.RestoringSession || cloudAuth.accountForSignOut != null,
        hasCatalogue = viewState.hasCatalogueAccountToSignOut,
        keptIntegrations = keptIntegrations,
        onConfirm = { confirmation ->
            signOutEverything = false
            intentDispatcher(ServerManagementIntent.OnSignOutEverything(affectedAccounts, confirmation.target))
        },
        onDismiss = { returnBulkFocus = true; signOutEverything = false },
    )
}

@Composable
internal fun ServerScreenHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    Row(
        modifier = modifier
            .fillMaxWidth()
            // Wide: on the page's centred column, so the back button sits over the cards' edge.
            .then(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier)
            .siteColumn()
            // Top 8: title centred 32 from the top, as Settings' other sub-screens.
            .padding(start = 8.dp, end = 20.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val backLabel = stringResource(StringRes.general_back)
        EmberTooltip(backLabel) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = backLabel,
                    tint = Ember.colors.ink,
                )
            }
        }
        Text(
            text = title,
            style = Ember.type.screenTitle.copy(fontSize = 26.sp, lineHeight = 32.sp),
            color = Ember.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
}

private val SyncKeys = setOf("cloud", "koreader", "readwise", "hardcover")

@Composable
private fun ServerListContent(
    viewState: ServerManagementViewState,
    failedLoginServerIds: Set<String>,
    intentDispatcher: IntentDispatcher<ServerManagementIntent>,
    onOpenDetails: (String) -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    onBack: () -> Unit,
    onBrowseCatalogue: (String) -> Unit,
    onCatalogueSettings: (String, Boolean) -> Unit,
    onSignOutEverything: () -> Unit,
    canSignOutEverything: Boolean,
    bulkSignOutFocus: FocusRequester,
    keptIntegrations: List<String>,
    showTitle: Boolean,
    sourceRow: @Composable (String) -> Unit,
) {
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    val servers = viewState.servers.associateBy { "server:${it.server.id}" }
    val catalogues = viewState.catalogueSources.associateBy { "catalogue:${it.server.id}" }
    Column(modifier = Modifier.fillMaxSize()) {
        if (showTitle) ServerScreenHeader(title = stringResource(StringRes.sources_title), onBack = onBack)
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val sidePad = if (wide) ((maxWidth - contentMaxWidth) / 2).coerceAtLeast(0.dp) else 0.dp
            val listState = rememberLazyListState()
            offerToPageScroll(listState)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = sidePad, end = sidePad, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val keys = sourceKeys(viewState.servers, viewState.catalogueSources, !viewState.isLoading && !viewState.serverListLoadFailed)
                val (syncKeys, libraryKeys) = keys.partition { it in SyncKeys }
                @Composable
                fun SourceGroup(group: List<String>) = EmberCard(contentPadding = 0.dp, modifier = Modifier.padding(horizontal = 20.dp)) {
                    group.forEachIndexed { index, key ->
                        if (index > 0) EmberRowDivider()
                        val serverWithStatus = servers[key]
                        val catalogue = catalogues[key]
                        when {
                            serverWithStatus != null -> {
                                val server = serverWithStatus.server
                                val status = serverWithStatus.toStatus(
                                    loginFailed = server.id in failedLoginServerIds,
                                    unreachable = server.id in viewState.unreachableServerIds,
                                    offline = server.id in viewState.offlineServerIds,
                                )
                                ServerCard(serverWithStatus, status, onOpenDetails = { onOpenDetails(server.id) })
                            }
                            catalogue != null -> {
                                val sourceId = catalogue.server.id
                                CatalogueSourceRow(catalogue.server.name, catalogue.status) { onCatalogueSettings(sourceId, false) }
                            }
                            else -> sourceRow(key)
                        }
                    }
                }
                item(key = "sync-header") { EmberSectionHeader(stringResource(StringRes.sources_group_sync), topPadding = 8.dp) }
                item(key = "sync-group") { SourceGroup(syncKeys) }
                if (libraryKeys.isNotEmpty()) {
                    item(key = "libraries-header") { EmberSectionHeader(stringResource(StringRes.sources_group_libraries), topPadding = 8.dp) }
                    item(key = "libraries-group") { SourceGroup(libraryKeys) }
                }
                if (viewState.isLoading) item(key = "loading") {
                    Box(Modifier.padding(horizontal = 20.dp)) { StatusLine(sourceStatusLine(SourceState.Loading, Unit), onAction = {}) }
                }
                if (viewState.serverListLoadFailed) item(key = "list-failed") {
                    StatusLine(sourceStatusLine(SourceState.Failed, ServerManagementIntent.RetryServerListLoad).copy(
                        headline = com.retro99.base.ui.compose.StatusText(StringRes.settings_server_list_load_failed),
                    ), onAction = { intentDispatcher(it) })
                }
                if (viewState.catalogueOperationFailed) item(key = "catalogue-error") {
                    StatusLine(sourceStatusLine(SourceState.Failed, Unit).copy(
                        headline = com.retro99.base.ui.compose.StatusText(StringRes.settings_server_operation_failed),
                        fix = null,
                    ), onAction = {})
                }
                item(key = "add") { AddServerButton(onClick = { intentDispatcher(ServerManagementIntent.OnAddServerClick) }) }
                if (canSignOutEverything) item(key = "sign-out-everything") {
                    // A destructive row at the bottom in the Remove style, a 48dp target (QA-BUG-2357).
                    EmberButton(
                        stringResource(StringRes.catalogue_sign_out_everything),
                        onSignOutEverything,
                        Modifier.fillMaxWidth().focusRequester(bulkSignOutFocus),
                        style = EmberButtonStyle.Text,
                        enabled = !viewState.isOperationInProgress,
                        destructive = true,
                    )
                }
                if (viewState.bulkSignOutFailed) item(key = "bulk-sign-out-failed") {
                    EmberMessageBox(stringResource(StringRes.settings_sign_out_failed), Modifier.padding(horizontal = 20.dp), isError = true) {
                        if (canSignOutEverything) {
                            EmberButton(stringResource(StringRes.app_settings_try_again), onSignOutEverything, style = EmberButtonStyle.Text)
                        }
                    }
                }
                viewState.signedOutAccounts?.let { accounts ->
                    item(key = "bulk-sign-out-success") {
                        val names = accounts.map { it.name }.toMutableList()
                        if (viewState.signedOutCatalogues) names += stringResource(StringRes.settings_signed_out_catalogues)
                        val result = stringResource(StringRes.settings_signed_out_bulk, qualifiedAccountList(names.map(::AnnotatedString)).text)
                        val staying = if (keptIntegrations.isNotEmpty()) {
                            " " + pluralStringResource(PluralRes.settings_sign_out_stays_connected, keptIntegrations.size, qualifiedAccountList(keptIntegrations.map(::AnnotatedString)).text)
                        } else ""
                        EmberMessageBox(result + staying, Modifier.padding(horizontal = 20.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        }
    }
}

@Composable
private fun AddServerButton(onClick: () -> Unit) {
    // A quiet text button in line with the rows, not a dashed box.
    EmberButton(stringResource(StringRes.servers_add), onClick, Modifier.fillMaxWidth().padding(horizontal = 20.dp), style = EmberButtonStyle.Text, icon = Icons.Outlined.Add)
}

@Composable
private fun ServerCard(serverWithStatus: ServerWithStatusUiModel, status: ServerStatus, onOpenDetails: () -> Unit) {
    val server = serverWithStatus.server
    val dropboxSpec = if (server.type == ServerType.Dropbox) com.retro99.dropbox.ui.rememberDropboxSourceSpec(server.id) else null
    val icon = if (server.type == ServerType.Dropbox) Icons.Outlined.FolderOpen else Icons.Outlined.Dns
    SyncSourceRow(server.name, icon, dropboxSpec ?: serverSourceStatusLine(status, server.type), onOpenDetails)
}

@Composable
internal fun ServerTile(name: String, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(14.dp)
    val isEink = Ember.style.isEink
    Box(
        modifier = modifier
            .size(44.dp)
            .clipFill(if (isEink) Color.Black else colors.navActive, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().take(1).uppercase(),
            style = Ember.type.cardTitle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
            color = if (isEink) Color.White else colors.accentText,
            modifier = Modifier.noSessionReplay().clearAndSetSemantics {}, // initial of the name read next to it
        )
    }
}

/** Dropbox's address is an API host no user knows or can use, so its card shows none. */
@Composable
internal fun ServerCardAddress(type: ServerType, baseUrl: String) {
    if (type != ServerType.Dropbox) HostLine(baseUrl)
}

@Composable
internal fun HostLine(baseUrl: String) {
    val colors = Ember.colors
    val encrypted = !ServerAddress.isInsecure(baseUrl)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (encrypted) Icons.Outlined.Lock else Icons.Outlined.NoEncryption,
            contentDescription = null,
            tint = colors.ink2,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (encrypted) {
                ServerAddress.authority(baseUrl)
            } else {
                "${ServerAddress.authority(baseUrl)} · ${stringResource(StringRes.servers_not_encrypted)}"
            },
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun StatusDot() {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(Ember.colors.success, CircleShape),
    )
}

@Composable
internal fun UnreachableServerDialog(dismiss: () -> Unit, onSave: () -> Unit) {
    com.retro99.base.ui.compose.EmberDialog(
        onDismissRequest = dismiss,
        title = stringResource(StringRes.address_unreachable_title),
        body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.address_unreachable_body)),
        actions = listOf(
            com.retro99.base.ui.compose.EmberDialogAction(stringResource(StringRes.general_cancel), com.retro99.base.ui.compose.EmberDialogActionStyle.Neutral, onClick = dismiss),
            com.retro99.base.ui.compose.EmberDialogAction(stringResource(StringRes.address_unreachable_save), com.retro99.base.ui.compose.EmberDialogActionStyle.Main, onClick = onSave),
        ),
    )
}

@Composable
internal fun DownloadsNotKeptDialog(serverName: String, titles: List<String>, keep: () -> Unit, onRemove: () -> Unit) {
    com.retro99.base.ui.compose.EmberDialog(
        onDismissRequest = keep,
        title = stringResource(StringRes.server_remove_not_kept_title),
        scrollBody = true,
        body = androidx.compose.ui.text.AnnotatedString(
            stringResource(
                if (isWebPlatform()) StringRes.server_remove_not_kept_body_web else StringRes.server_remove_not_kept_body,
                serverName,
                titles.joinToString("\n") { title -> "• $title" },
            ),
        ),
        actions = listOf(
            com.retro99.base.ui.compose.EmberDialogAction(stringResource(StringRes.general_cancel), com.retro99.base.ui.compose.EmberDialogActionStyle.Neutral, onClick = keep),
            com.retro99.base.ui.compose.EmberDialogAction(
                stringResource(StringRes.server_remove_not_kept_confirm),
                com.retro99.base.ui.compose.EmberDialogActionStyle.Destructive,
                onClick = onRemove,
            ),
        ),
    )
}
