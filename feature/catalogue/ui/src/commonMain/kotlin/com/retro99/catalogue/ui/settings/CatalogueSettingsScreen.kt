package com.retro99.catalogue.ui.settings

import com.retro99.base.ui.compose.CentredPage
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.compose.timeAgoText
import com.retro99.base.timeAgo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.*
import com.retro99.catalogue.ui.access.ServerAccessRows
import com.retro99.catalogue.ui.add.*
import com.retro99.catalogue.ui.sources.CatalogueAddDialogs
import com.retro99.catalogue.ui.sources.CataloguePasswordField
import com.retro99.catalogue.ui.sources.addErrorMessage
import com.retro99.catalogue.ui.sources.catalogueReadyText
import com.retro99.catalogue.ui.sources.readingColumn
import com.retro99.server.api.*
import com.retro99.translations.StringRes
import com.retro99.translations.PluralRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.*
import kotlin.time.Clock

@Composable
fun CatalogueSettingsScreen(
    sourceId: String,
    onBack: () -> Unit,
    onBrowse: (String) -> Unit,
    initiallyEditAccount: Boolean = false,
    /** The person removed this catalogue: the page that opened this one is gone too, so the host decides where to go and what to say. */
    onRemoved: (CatalogueRemoval) -> Unit = { onBack() },
) {
    val viewModel: CatalogueSettingsViewModel = koinViewModel(key = "catalogue-settings-$sourceId") { parametersOf(sourceId) }
    val controller = viewModel.controller
    val state by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    var editor by remember { mutableStateOf<CatalogueAddFlow?>(null) }
    var initialHandled by remember { mutableStateOf(false) }
    LaunchedEffect(state.closed) { if (state.closed) state.removed?.let(onRemoved) ?: onBack() }
    LaunchedEffect(state.source, initiallyEditAccount) {
        if (!initialHandled && state.source != null) {
            initialHandled = true
            if (initiallyEditAccount) editor = controller.openAccountEditor()
        }
    }
    val dismiss = { controller.dismissDialog(); editor = null }
    // Discard returns to the row that opened the sheet (D10).
    val editAddressFocus = remember { FocusRequester() }
    var refocusAddress by remember { mutableStateOf(false) }
    LaunchedEffect(refocusAddress, editor) {
        if (!refocusAddress || editor != null) return@LaunchedEffect
        runCatching { editAddressFocus.requestFocus() }
        refocusAddress = false
    }
    val editorState = editor?.state?.collectAsState()?.value
    LaunchedEffect(editorState?.addedSourceId) {
        if (editorState?.addedSourceId != null) dismiss()
    }
    CatalogueSettingsContent(
        state = state,
        onBack = onBack,
        onBrowse = { if (state.canBrowse) onBrowse(sourceId) },
        onShowAddress = controller::toggleAddressVisibility,
        onEditAddress = { editor = controller.openAddressEditor() },
        editAddressFocus = editAddressFocus,
        onEditAccount = { editor = controller.openAccountEditor() },
        onRemoveAccount = controller::askRemoveAccount,
        onEnabled = { scope.launch { controller.setEnabled(it) } },
        onSaveAccess = { headers, local -> scope.launch { controller.saveAccess(headers, local) } },
        onRemoveCatalogue = { scope.launch { controller.askRemoveCatalogue() } },
        onConfirmRemoveAccount = { scope.launch { controller.confirmRemoveAccount() } },
        onConfirmRemoveCatalogue = { scope.launch { controller.confirmRemoveCatalogue() } },
        onDismissDialog = dismiss,
    )
    if (editor != null && state.dialog in setOf(CatalogueSettingsDialog.Address, CatalogueSettingsDialog.Account)) {
        CatalogueSettingsEditor(requireNotNull(editor), state.dialog == CatalogueSettingsDialog.Account, state.source?.config?.name.orEmpty(), dismiss, onDiscarded = { refocusAddress = true })
    }
}

/** Production content is also the fixture surface; callbacks never persist fixture data. */
@Composable
fun CatalogueSettingsContent(
    state: CatalogueSettingsState,
    onBack: () -> Unit = {},
    onBrowse: () -> Unit = {},
    onShowAddress: () -> Unit = {},
    onEditAddress: () -> Unit = {},
    editAddressFocus: FocusRequester? = null,
    onEditAccount: () -> Unit = {},
    onRemoveAccount: () -> Unit = {},
    onEnabled: (Boolean) -> Unit = {},
    onSaveAccess: (List<com.retro99.server.api.ServerHeader>, String?) -> Unit = { _, _ -> },
    onRemoveCatalogue: () -> Unit = {},
    onConfirmRemoveAccount: () -> Unit = {},
    onConfirmRemoveCatalogue: () -> Unit = {},
    onDismissDialog: () -> Unit = {},
    now: Long = Clock.System.now().toEpochMilliseconds(),
    deviceName: String = catalogueDeviceName(),
) {
    val source = state.source
    val webdav = source?.config?.type == com.retro99.server.api.ServerType.Webdav
    CentredPage {
        Column(Modifier.fillMaxSize().background(Ember.colors.bg).statusBarsPadding()) {
            EmberTopBar(source?.config?.name.orEmpty(), onBack = onBack)
            if (source == null) {
                if (state.failed) Text(stringResource(StringRes.settings_server_list_load_failed), color = Ember.colors.error, modifier = Modifier.padding(24.dp))
                return@Column
            }
            val status = if (source.config.enabled) source.status else source.status.copy(access = ServerAccessState.TurnedOff)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).readingColumn().padding(bottom = 28.dp)) {
                Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CatalogueTile(source.config.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        CatalogueStatusLine(catalogueLibraryStatus(status, now), now, accountInStatus = false)
                        val checked = catalogueSettingsCheckedAt(status)
                        val header = if (checked == null) stringResource(if (webdav) StringRes.webdav_type_name else StringRes.catalogue_type_name_with_protocol)
                            else stringResource(if (webdav) StringRes.webdav_settings_header_time else StringRes.catalogue_settings_header_time, timeAgoText(timeAgo(checked, now)))
                        Text(header, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 19.sp), color = Ember.colors.ink2)
                    }
                }
                if (state.canBrowse) {
                    val browseA11y = stringResource(StringRes.catalogue_a11y_browse, source.config.name)
                    EmberButton(stringResource(StringRes.catalogue_browse), onBrowse, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).semantics { contentDescription = browseA11y },
                        enabled = !state.busy)
                }
                if (!source.config.enabled || status.access == ServerAccessState.TurnedOff) {
                    EmberCard(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), contentPadding = 16.dp) {
                        Text(stringResource(StringRes.catalogue_turned_off_note), style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp), color = Ember.colors.ink)
                        Spacer(Modifier.height(12.dp))
                        EmberButton(stringResource(StringRes.catalogue_turn_on), { onEnabled(true) }, enabled = !state.busy)
                    }
                } else if (status.access == ServerAccessState.SignInUnsupported) {
                    EmberMessageBox(stringResource(StringRes.catalogue_unsupported_note_body), Modifier.padding(horizontal = 20.dp, vertical = 4.dp), title = stringResource(StringRes.catalogue_unsupported_note_title), isError = true)
                }
                if (state.failed) Text(stringResource(StringRes.settings_server_operation_failed), style = Ember.type.meta, color = Ember.colors.error, modifier = Modifier.padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite })
                EmberSectionHeader(stringResource(StringRes.catalogue_settings_group_connection))
                CatalogueGroupCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(stringResource(StringRes.catalogue_address_label), style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.ink2)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // A zero-width break opportunity at every boundary, including long keys and ports.
                            Text(state.displayAddress.toCharArray().joinToString("\u200b"), style = Ember.type.label.copy(fontSize = 16.sp, lineHeight = 21.sp, lineBreak = LineBreak.Simple), color = Ember.colors.ink,
                                modifier = Modifier.weight(1f).clearAndSetSemantics { text = AnnotatedString(state.displayAddress) })
                            if (state.hasKey) {
                                Spacer(Modifier.width(10.dp))
                                val addressA11y = stringResource(if (state.showAddress) StringRes.catalogue_a11y_address_hide else StringRes.catalogue_a11y_address_show)
                                EmberButton(stringResource(if (state.showAddress) StringRes.catalogue_address_hide else StringRes.catalogue_address_show), onShowAddress,
                                    Modifier.semantics { contentDescription = addressA11y }, style = EmberButtonStyle.Outline, compact = true)
                            }
                        }
                    }
                    EmberRowDivider()
                    CatalogueSettingAction(stringResource(StringRes.catalogue_edit_address), onEditAddress, enabled = !state.busy, modifier = editAddressFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                    if (ServerHeaders.supports(source.config.type)) EmberRowDivider()
                    ServerAccessRows(
                        type = source.config.type,
                        mainAddress = source.config.baseUrl,
                        headers = source.config.headers,
                        localAddress = source.config.localAddress,
                        enabled = !state.busy,
                        onSaveHeaders = { onSaveAccess(it, source.config.localAddress) },
                        onSaveLocalAddress = { onSaveAccess(source.config.headers, it) },
                        homeWifi = true,
                    )
                }
                EmberSectionHeader(stringResource(StringRes.catalogue_settings_group_account))
                CatalogueGroupCard {
                    if (status.access != ServerAccessState.SignInUnsupported) {
                        EmberSettingRow(
                            title = source.accountName?.let { stringResource(StringRes.catalogue_status_saved_account, it) } ?: stringResource(StringRes.catalogue_account_none_title),
                            subtitle = if (source.accountName != null) stringResource(StringRes.catalogue_account_saved_on_device, deviceName)
                                else when (status.access) {
                                    ServerAccessState.Public -> stringResource(StringRes.catalogue_account_none_body)
                                    ServerAccessState.SignInNeeded -> stringResource(StringRes.catalogue_account_asked_body)
                                    else -> null
                                },
                        )
                        EmberRowDivider()
                        CatalogueSettingAction(stringResource(if (source.accountName == null) StringRes.catalogue_add_account_details else StringRes.catalogue_edit_account_details), onEditAccount, enabled = !state.busy)
                        if (source.accountName != null) EmberRowDivider()
                    }
                    if (source.accountName != null || status.access == ServerAccessState.SignInUnsupported) {
                        CatalogueSettingAction(stringResource(StringRes.catalogue_remove_account_details_ask), onRemoveAccount, enabled = !state.busy)
                    }
                }
                EmberSectionHeader(stringResource(if (webdav) StringRes.webdav_settings_group_server else StringRes.catalogue_settings_group_catalogue))
                CatalogueGroupCard {
                    EmberSwitchRow(
                        title = stringResource(if (webdav) StringRes.webdav_use_this_server else StringRes.catalogue_use_this_catalogue),
                        subtitle = stringResource(if (source.config.enabled) StringRes.catalogue_use_this_catalogue_on else StringRes.catalogue_use_this_catalogue_off),
                        enabled = !state.busy,
                        checked = source.config.enabled,
                        onCheckedChange = onEnabled,
                    )
                    EmberRowDivider()
                    CatalogueSettingAction(stringResource(if (webdav) StringRes.webdav_remove_server_row else StringRes.catalogue_remove_catalogue_row), onRemoveCatalogue, destructive = true, enabled = !state.busy)
                }
            }
        }
    }
    if (source != null) when (state.dialog) {
        CatalogueSettingsDialog.RemoveAccount -> CatalogueConfirmDialog(
            stringResource(StringRes.catalogue_remove_account_title, source.config.name), stringResource(StringRes.catalogue_remove_account_body),
            stringResource(StringRes.catalogue_remove), onConfirmRemoveAccount, onDismissDialog, state.busy,
        )
        CatalogueSettingsDialog.RemoveCatalogue -> state.downloadedBooks?.let { count ->
            val body = if (webdav) stringResource(StringRes.webdav_remove_body, deviceName) else catalogueRemoveBody(count, state.unfinishedDownloads, deviceName)
            CatalogueConfirmDialog(stringResource(StringRes.catalogue_remove_title, source.config.name), body, stringResource(if (webdav) StringRes.webdav_remove_server else StringRes.catalogue_remove_catalogue), onConfirmRemoveCatalogue, onDismissDialog, state.busy)
        }
        else -> Unit
    }
}

@Composable
private fun CatalogueSettingAction(text: String, onClick: () -> Unit, destructive: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Ember.type.label.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = if (destructive) Ember.colors.destructive else Ember.colors.accentText, modifier = Modifier.weight(1f))
        if (!destructive) EmberChevron()
    }
}

@Composable
private fun CatalogueGroupCard(content: @Composable ColumnScope.() -> Unit) {
    EmberCard(contentPadding = 0.dp, modifier = Modifier.padding(horizontal = 20.dp)
        .then(if (!Ember.style.isEink) Modifier.border(Ember.style.border, Ember.colors.line, RoundedCornerShape(20.dp)) else Modifier), content = content)
}

@Composable
private fun CatalogueConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, dismiss: () -> Unit, busy: Boolean) {
    // The one confirm dialog: Cancel left, the destructive action right (QA-BUG-2280).
    EmberDialog(
        onDismissRequest = { if (!busy) dismiss() }, title = title, body = AnnotatedString(body),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.catalogue_cancel), enabled = !busy, onClick = dismiss),
            EmberDialogAction(confirm, EmberDialogActionStyle.Destructive, enabled = !busy, showProgress = busy, onClick = onConfirm),
        ),
    )
}

@Composable
fun CatalogueSettingsEditor(flow: CatalogueAddFlow, accountOnly: Boolean, name: String, onDismiss: () -> Unit, deviceName: String = catalogueDeviceName(), requestFocus: Boolean = true, onDiscarded: () -> Unit = {}) {
    val state by flow.state.collectAsState()
    // Edit address asks before dropping a changed address; a sign-in sheet never asks, closing it means "not now" (D10).
    val savedAddress = remember(flow) { flow.state.value.address }
    val guardedDismiss = rememberGuardedDismiss(!accountOnly && textSheetFilled(savedAddress, state.address), onDiscarded, onDismiss)
    val scope = rememberCoroutineScope()
    val passwordFocus = remember { FocusRequester() }
    val addressFocus = remember { FocusRequester() }
    val addressLabel = stringResource(StringRes.catalogue_add_address_label)
    // The web gives the account's two fields to the browser's password manager as a real form.
    val credentialForm = rememberCredentialForm(
        username = state.username,
        onUsernameChange = flow::updateUsername,
        password = state.password,
        onPasswordChange = flow::updatePassword,
        onSubmit = { if (state.isEditable) scope.launch { flow.submit() } },
    )
    LaunchedEffect(state.error, state.focusAddress) {
        if (requestFocus && state.error == CatalogueAddError.WrongCredentials) passwordFocus.requestFocus()
        else if (requestFocus && state.focusAddress && !accountOnly) addressFocus.requestFocus()
    }
    // A form is a sheet, not a dialog (QA-BUG-2280).
    val action = when (state.phase) {
        CatalogueAddPhase.Checking -> StringRes.catalogue_add_checking
        CatalogueAddPhase.SigningIn -> StringRes.catalogue_add_signing_in
        CatalogueAddPhase.Idle -> if (accountOnly) StringRes.catalogue_sign_in else StringRes.catalogue_save
    }
    if (state.dialog == null) EmberFormSheet(
        title = stringResource(if (accountOnly) StringRes.catalogue_sign_in_title else StringRes.catalogue_edit_address, *if (accountOnly) arrayOf(name) else emptyArray()),
        onDismiss = guardedDismiss,
        actionLabel = stringResource(action),
        onAction = { credentialForm.submit() },
        actionEnabled = state.isEditable,
        cancelLabel = stringResource(StringRes.catalogue_cancel),
    ) {
        run {
            if (!accountOnly) {
                Text(stringResource(StringRes.catalogue_edit_address_origin_warning_headers), style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp), color = Ember.colors.ink2)
                Text(addressLabel, style = Ember.type.label, color = Ember.colors.ink)
                BasicTextField(
                    value = state.address, onValueChange = flow::updateAddress, readOnly = !state.isEditable,
                    textStyle = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp, color = Ember.colors.ink), cursorBrush = SolidColor(Ember.colors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.noSessionReplay().fillMaxWidth().heightIn(min = 90.dp).focusRequester(addressFocus)
                        .background(Ember.colors.bg, RoundedCornerShape(16.dp)).border(2.dp, if (state.error != null) Ember.colors.error else Ember.colors.accent, RoundedCornerShape(16.dp)).padding(16.dp)
                        .semantics { contentDescription = addressLabel },
                )
                Text(stringResource(StringRes.catalogue_edit_address_helper), style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.ink2)
            } else Text(stringResource(StringRes.catalogue_sign_in_body, deviceName), style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp), color = Ember.colors.ink2)
            if (state.needsAccount) {
                CredentialFormArea(credentialForm, spacing = 12.dp, inPopup = true) {
                EmberTextField(value = state.username, onValueChange = flow::updateUsername, label = stringResource(StringRes.catalogue_username), enabled = state.isEditable,
                    isError = state.error == CatalogueAddError.WrongCredentials, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), webInput = CredentialInput.Username)
                CataloguePasswordField(state.password, flow::updatePassword, enabled = state.isEditable, error = state.error == CatalogueAddError.WrongCredentials,
                    errorText = if (state.error == CatalogueAddError.WrongCredentials) addErrorMessage(CatalogueAddError.WrongCredentials, flow.kind) else null, focusRequester = passwordFocus)
                }
                Text(stringResource(StringRes.catalogue_password_helper), style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2)
            }
            if (state.error != null && state.error != CatalogueAddError.WrongCredentials) Text(addErrorMessage(requireNotNull(state.error), flow.kind), style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
    CatalogueAddDialogs(state, flow, flow::dismissDialog, scope, deviceName)
}

@Composable
fun CatalogueLibraryCard(
    config: ServerConfig,
    allSources: List<ServerConfig>,
    status: CatalogueAccessStatus,
    onDetails: () -> Unit,
    onAction: (CatalogueLibraryAction) -> Unit,
    now: Long = Clock.System.now().toEpochMilliseconds(),
    enabled: Boolean = true,
    patronAccount: Boolean = false,
) {
    val presented = catalogueLibraryStatus(if (config.enabled) status else status.copy(access = ServerAccessState.TurnedOff), now)
    val summary = catalogueStatusText(presented, now)
    val cardDescription = stringResource(if (config.type == com.retro99.server.api.ServerType.Webdav) StringRes.webdav_a11y_card else StringRes.catalogue_a11y_library_card, config.name, summary)
    EmberCard(contentPadding = 0.dp, onClick = onDetails, modifier = Modifier
        .then(if (!Ember.style.isEink) Modifier.border(Ember.style.border, Ember.colors.line, RoundedCornerShape(20.dp)) else Modifier)
        .semantics { contentDescription = cardDescription }) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                CatalogueTile(config.name)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(config.name, style = Ember.type.label.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink)
                    Text(rowAddress(config, allSources), style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.ink2)
                }
                EmberChevron()
            }
            Spacer(Modifier.height(12.dp))
            if (presented.action in setOf(CatalogueLibraryAction.Account, CatalogueLibraryAction.Details, CatalogueLibraryAction.Retry)) {
                val body = when (presented.action) {
                    CatalogueLibraryAction.Account -> if (patronAccount) StringRes.catalogue_status_sign_in_needed_body_patron else StringRes.catalogue_status_sign_in_needed_body
                    CatalogueLibraryAction.Details -> StringRes.catalogue_status_unsupported_body
                    else -> StringRes.catalogue_status_error_body
                }
                EmberMessageBox(stringResource(body), title = summary, isError = true)
            } else {
                CatalogueStatusLine(presented, now)
                val sub = presented.checkedAt?.let { stringResource(StringRes.catalogue_checked_time, timeAgoText(timeAgo(it, now))) }
                    ?: if (presented.action == CatalogueLibraryAction.TurnOn) stringResource(StringRes.catalogue_status_off_body) else null
                if (sub != null) Text(sub, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp), color = Ember.colors.ink2, modifier = Modifier.padding(start = 16.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                val label = when (presented.action) {
                    CatalogueLibraryAction.Browse -> StringRes.catalogue_browse
                    CatalogueLibraryAction.Account -> StringRes.catalogue_add_account_details
                    CatalogueLibraryAction.Details -> StringRes.catalogue_details
                    CatalogueLibraryAction.TurnOn -> StringRes.catalogue_turn_on
                    CatalogueLibraryAction.Retry -> StringRes.catalogue_try_again
                }
                val a11y = when (presented.action) {
                    CatalogueLibraryAction.Browse -> StringRes.catalogue_a11y_browse
                    CatalogueLibraryAction.Account -> StringRes.catalogue_a11y_add_account_details
                    CatalogueLibraryAction.Details -> StringRes.catalogue_a11y_details
                    CatalogueLibraryAction.TurnOn -> StringRes.catalogue_a11y_turn_on
                    CatalogueLibraryAction.Retry -> StringRes.catalogue_a11y_try_again
                }
                val actionA11y = stringResource(a11y, config.name)
                EmberButton(stringResource(label), { onAction(presented.action) }, Modifier.weight(1f, fill = false).semantics { contentDescription = actionA11y },
                    style = if (presented.action in setOf(CatalogueLibraryAction.Account, CatalogueLibraryAction.Retry)) EmberButtonStyle.Primary else EmberButtonStyle.Outline,
                    enabled = enabled, compact = true)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(if (config.type == com.retro99.server.api.ServerType.Webdav) StringRes.webdav_type_name else StringRes.catalogue_type_name), style = Ember.type.meta.copy(fontSize = if (Ember.style.isEink) 13.sp else 12.sp), color = Ember.colors.ink2)
            }
        }
    }
}

@Composable
private fun CatalogueTile(name: String) {
    // Decoration: the catalogue's name is written beside it.
    Box(Modifier.size(44.dp).background(Ember.colors.navActive, RoundedCornerShape(14.dp)).noSessionReplay().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), style = Ember.type.cardTitle.copy(fontSize = 20.sp), color = Ember.colors.navActiveContent)
    }
}

/** What a catalogue with no account says in Settings: the same words as the catalogue screen. */
internal fun publicStatusText(needsConnector: Boolean): org.jetbrains.compose.resources.StringResource = catalogueReadyText(needsConnector)

/** Manage states the account once, in its own row, so its status is only "Ready" (D9). */
private fun readyStatusText(needsConnector: Boolean) = if (needsConnector) StringRes.catalogue_preset_needs_connector else StringRes.catalogue_status_ready

@Composable
private fun catalogueStatusText(status: CatalogueLibraryStatus, now: Long, accountInStatus: Boolean = true): String = when {
    status.isLastError -> stringResource(StringRes.catalogue_error_time, timeAgoText(timeAgo(status.errorAt ?: now, now)))
    else -> when (val access = status.access) {
        ServerAccessState.Public -> stringResource(if (accountInStatus) publicStatusText(catalogueNeedsConnector()) else readyStatusText(catalogueNeedsConnector()))
        is ServerAccessState.SignedIn -> if (accountInStatus) stringResource(StringRes.catalogue_status_saved_account, access.name) else stringResource(readyStatusText(catalogueNeedsConnector()))
        ServerAccessState.SignInNeeded -> stringResource(StringRes.catalogue_status_sign_in_needed_title)
        ServerAccessState.SignInUnsupported -> stringResource(StringRes.catalogue_status_unsupported_title)
        ServerAccessState.TurnedOff -> stringResource(StringRes.catalogue_status_off_title)
    }
}

@Composable
private fun CatalogueStatusLine(status: CatalogueLibraryStatus, now: Long, accountInStatus: Boolean = true) {
    val color = when {
        status.isLastError || status.access in setOf(ServerAccessState.SignInNeeded, ServerAccessState.SignInUnsupported) -> Ember.colors.error
        status.access == ServerAccessState.TurnedOff -> Ember.colors.ink2
        else -> Ember.colors.ink
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val hollow = status.access == ServerAccessState.Public && !status.isLastError
        Box(Modifier.size(8.dp).then(if (hollow) Modifier.border(1.dp, Ember.colors.ink2, CircleShape) else Modifier.background(color, CircleShape)))
        Spacer(Modifier.width(8.dp))
        Text(catalogueStatusText(status, now, accountInStatus), style = Ember.type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), color = color)
    }
}

/** D10: what removing a catalogue does, in one paragraph: it leaves, its details go, unfinished downloads stop, finished books stay. */
@Composable
private fun catalogueRemoveBody(books: Long, unfinished: Int, deviceName: String): String {
    val stays = if (books == 0L) stringResource(StringRes.catalogue_remove_stay_none)
    else pluralStringResource(PluralRes.catalogue_remove_stay_count, books.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), books)
    return listOfNotNull(
        stringResource(StringRes.catalogue_remove_lead, deviceName),
        if (unfinished > 0) pluralStringResource(PluralRes.catalogue_remove_cancelled_count, unfinished, unfinished) else null,
        stays,
    ).joinToString(" ")
}
