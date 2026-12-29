package com.retro99.catalogue.ui.sources

import com.retro99.base.ui.compose.CentredPage
import com.retro99.base.server.ServerAddress
import com.retro99.base.server.isLocalNetworkName
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.catalogue.ui.downloads.DownloadsButton
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.windowSize
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.formColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.retro99.base.ui.compose.EmberBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import com.retro99.base.server.ServerType
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.compose.LocalLeaveGuard
import com.retro99.catalogue.ui.add.DiscardPrompt
import com.retro99.catalogue.ui.add.differsFrom
import com.retro99.catalogue.ui.downloads.catalogueAnnouncementSender
import com.retro99.catalogue.ui.add.addressProblem
import com.retro99.catalogue.ui.add.AddressProblem
import com.retro99.catalogue.ui.add.catalogueConnectorStoreUrl
import org.jetbrains.compose.resources.StringResource
import resources.translations.catalogue_sources_connector_note
import resources.translations.web_server_notice_get_connector_link
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.CredentialFormArea
import com.retro99.base.ui.compose.CredentialInput
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.accentOnNavActive
import com.retro99.base.ui.compose.onAccentOnNavActive
import com.retro99.base.ui.compose.selectedRowText
import com.retro99.base.ui.compose.LocalCredentialInputs
import com.retro99.base.ui.compose.rememberCredentialForm
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberSwitch
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.catalogue.ui.add.CatalogueAddDialog
import com.retro99.catalogue.ui.add.CatalogueAddError
import com.retro99.catalogue.ui.add.CatalogueAddFlow
import com.retro99.catalogue.ui.add.CatalogueAddPhase
import com.retro99.catalogue.ui.add.CatalogueAddStore
import com.retro99.catalogue.ui.add.CatalogueAddViewState
import com.retro99.catalogue.ui.add.CatalogueAddressValidator
import com.retro99.catalogue.ui.add.CatalogueHttpPolicy
import com.retro99.catalogue.ui.add.WebdavAddStore
import com.retro99.catalogue.ui.add.WebdavAddressValidator
import com.retro99.catalogue.ui.add.catalogueNeedsConnector
import com.retro99.catalogue.ui.add.catalogueDeviceName
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.catalogue_add_account_optional
import resources.translations.catalogue_add_address_helper_v2
import resources.translations.catalogue_add_asks_account
import resources.translations.catalogue_add_needs_address
import resources.translations.catalogue_add_title
import resources.translations.catalogue_address_problem_no_host
import resources.translations.catalogue_address_problem_scheme
import resources.translations.catalogue_address_problem_spaces
import resources.translations.catalogue_add_address_label
import resources.translations.catalogue_add_anyway
import resources.translations.catalogue_add_catalogue
import resources.translations.catalogue_add_checking
import resources.translations.catalogue_add_error_duplicate
import resources.translations.catalogue_add_error_invalid
import resources.translations.catalogue_add_error_save_failed
import resources.translations.catalogue_add_error_sign_in_needed
import resources.translations.catalogue_add_error_unreachable
import resources.translations.catalogue_add_error_web_page
import resources.translations.catalogue_add_error_wrong_credentials
import resources.translations.catalogue_address_label
import resources.translations.catalogue_add_without_account
import resources.translations.catalogue_cancel
import resources.translations.catalogue_certificate_body
import resources.translations.catalogue_certificate_title
import resources.translations.catalogue_change_address
import resources.translations.add_books_free_row
import resources.translations.free_books_connect_link
import resources.translations.catalogue_saved_heading
import resources.translations.catalogue_browse
import resources.translations.catalogue_go_back
import resources.translations.address_unreachable_save
import resources.translations.address_unreachable_body
import resources.translations.address_unreachable_title
import resources.translations.catalogue_try_http_action
import resources.translations.catalogue_try_http_body
import resources.translations.catalogue_try_http_title
import resources.translations.catalogue_http_blocked_body
import resources.translations.catalogue_http_blocked_title
import resources.translations.catalogue_http_body
import resources.translations.catalogue_http_title
import resources.translations.catalogue_needs_account
import resources.translations.catalogue_needs_account_helper
import resources.translations.catalogue_ok
import resources.translations.catalogue_password
import resources.translations.catalogue_password_helper
import resources.translations.catalogue_password_http_blocked_body
import resources.translations.catalogue_password_http_body
import resources.translations.catalogue_password_http_local_action
import resources.translations.catalogue_password_http_local_body
import resources.translations.catalogue_password_http_local_name_body
import resources.translations.catalogue_password_http_local_title
import resources.translations.catalogue_password_http_title
import resources.translations.catalogue_discard_form_done
import resources.translations.catalogue_discard_webdav_title
import resources.translations.catalogue_discard_form_title
import resources.translations.catalogue_discard_form_body
import resources.translations.catalogue_account_removed_from_form
import resources.translations.catalogue_remove_account_details
import resources.translations.catalogue_preset_needs_connector
import resources.translations.catalogue_preset_not_part_note
import resources.translations.catalogue_save_and_browse
import resources.translations.catalogue_preset_destination
import resources.translations.catalogue_preset_terms_link
import resources.translations.catalogue_sign_in
import resources.translations.catalogue_sign_in_body
import resources.translations.catalogue_sign_in_title
import resources.translations.catalogue_add_signing_in
import androidx.compose.ui.graphics.Color
import resources.translations.catalogue_sources_account_required
import resources.translations.catalogue_sources_section_free
import resources.translations.catalogue_status_off_title
import resources.translations.catalogue_status_public
import resources.translations.catalogue_status_sign_in_needed_title
import resources.translations.catalogue_status_saved_account
import resources.translations.webdav_add_button
import resources.translations.webdav_add_needs_address
import resources.translations.webdav_add_title
import resources.translations.webdav_address_helper
import resources.translations.webdav_address_label
import resources.translations.webdav_error_forbidden
import resources.translations.webdav_error_server_trouble
import resources.translations.catalogue_add_error_forbidden
import resources.translations.catalogue_add_error_server_trouble
import resources.translations.webdav_error_duplicate
import resources.translations.webdav_error_not_server
import resources.translations.webdav_error_save_failed
import resources.translations.webdav_error_sign_in_needed
import resources.translations.webdav_error_unreachable
import resources.translations.webdav_error_web_page
import resources.translations.webdav_error_wrong_credentials
import resources.translations.webdav_needs_account_helper
import resources.translations.webdav_password_helper
import resources.translations.catalogue_status_unsupported_title
import resources.translations.catalogue_unsupported_blocked_body
import resources.translations.catalogue_unsupported_blocked_title
import resources.translations.catalogue_unsupported_sign_in_body
import resources.translations.catalogue_username
import resources.translations.login_hide_password
import resources.translations.login_show_password
import com.retro99.base.ui.compose.clipFill

private data class AddTarget(val preset: CataloguePreset?)

/** "Free books": the classics shelf and the preset catalogues, an added one marked "In your sources". */
@Composable
fun CatalogueSourcesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onBrowseCatalogue: (String) -> Unit = {},
    onDownloads: () -> Unit = {},
    onCatalogueSettings: (String) -> Unit = {},
    /** "Have a catalogue address? Connect it": the add-a-source flow. */
    onConnect: () -> Unit = {},
    /** The classics shelf, from the screen that knows the starter catalogue. */
    starterBooks: (@Composable () -> Unit)? = null,
    /** The preset whose page is open: a route of its own, so system Back returns to the list (D3). */
    presetId: String? = null,
    onPresetOpen: (String) -> Unit = {},
) {
    val viewModel: CatalogueSourcesViewModel = koinViewModel()
    val viewState by viewModel.state.collectAsState()
    val validator: CatalogueAddressValidator = koinInject()
    val store: CatalogueAddStore = koinInject()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val selectedPreset = presetId?.let { id -> viewState.presets.firstOrNull { it.id == id } }
    var addTarget by remember { mutableStateOf<AddTarget?>(null) }
    var signInSheet by remember { mutableStateOf(false) }
    var presetCheck by remember { mutableStateOf<CataloguePreset?>(null) }

    val flow = remember(addTarget) {
        addTarget?.let { target ->
            CatalogueAddFlow(
                validator = validator,
                store = store,
                allowHttp = CatalogueHttpPolicy.allowHttp,
                initialAddress = target.preset?.address.orEmpty(),
                needsAccount = target.preset?.needsAccount == true,
                listEntriesAreBooks = target.preset?.listEntriesAreBooks == true,
                searchTemplate = target.preset?.searchTemplate,
            )
        }
    }
    val observedAddState = flow?.state?.collectAsState()
    val addState = observedAddState?.value ?: CatalogueAddViewState()
    DisposableEffect(flow) {
        onDispose { flow?.cancel() }
    }

    LaunchedEffect(flow, presetCheck) {
        val preset = presetCheck ?: return@LaunchedEffect
        if (flow != null && addTarget?.preset?.id == preset.id) {
            submitCataloguePreset(flow, preset.name) { presetCheck = null }
        }
    }
    LaunchedEffect(addState.addedSourceId) {
        val added = addState.addedSourceId ?: return@LaunchedEffect
        signInSheet = false
        presetCheck = null
        addTarget = null
        // Browsing it is why it was added; Back comes to this list, where it now sits marked "In your sources".
        onBrowseCatalogue(added)
    }
    LaunchedEffect(addState.error, selectedPreset, addState.needsAccount) {
        if (selectedPreset != null && addState.error == CatalogueAddError.SignInNeeded && addState.needsAccount) {
            if (addTarget == null) addTarget = AddTarget(selectedPreset)
            signInSheet = true
        }
    }

    when {
        selectedPreset != null -> PresetDetailScreen(
            preset = requireNotNull(selectedPreset),
            isChecking = addState.phase != CatalogueAddPhase.Idle,
            error = addState.error,
            onBack = {
                signInSheet = false
                addTarget = null
                onBack()
            },
            onAdd = {
                val preset = requireNotNull(selectedPreset)
                addTarget = AddTarget(preset)
                if (preset.needsAccount) signInSheet = true else presetCheck = preset
            },
            onTerms = { selectedPreset?.termsUrl?.let(uriHandler::openUri) },
            modifier = modifier,
        )
        presetId != null -> {
            // The preset list is still loading, or the id is not one of them: nothing to show, so go back once it is known.
            Box(modifier.fillMaxSize().background(Ember.colors.bg))
            LaunchedEffect(viewState.isLoadingPresets) { if (!viewState.isLoadingPresets) onBack() }
        }
        else -> CatalogueSourcesContent(
            viewState = viewState,
            onBack = onBack,
            onDownloads = onDownloads,
            onCatalogueClick = { row ->
                if (row.account == CatalogueAccountState.SignInUnsupported || !row.config.enabled) onCatalogueSettings(row.config.id)
                else onBrowseCatalogue(row.config.id)
            },
            onPresetClick = { onPresetOpen(it.id) },
            onPublicCatalogue = onBrowseCatalogue,
            onConnectClick = onConnect,
            starterBooks = starterBooks,
            modifier = modifier,
        )
    }

    if (signInSheet && flow != null && selectedPreset != null) {
        CatalogueSignInSheet(
            preset = selectedPreset!!,
            state = addState,
            flow = flow,
            onDismiss = { signInSheet = false },
            scope = scope,
        )
    }
    if (flow != null && addState.dialog != null) {
        CatalogueAddDialogs(
            state = addState,
            flow = flow,
            onDismiss = flow::dismissDialog,
            scope = scope,
        )
    }
}

/** The add form for one catalogue or WebDAV server, opened from Connect a source and from the login flow's type picker. */
@Composable
fun CatalogueStandaloneAddScreen(
    onBack: () -> Unit,
    onCatalogueAdded: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialAddress: String = "",
    initialNeedsAccount: Boolean = false,
    initialUsername: String = "",
    /** [ServerType.Webdav] adds a WebDAV server (Nextcloud, ownCloud and the like) instead of an OPDS catalogue. */
    kind: ServerType = ServerType.Opds,
    /** The person chose Discard on the question that guards a filled form: the host sends focus back to the row that opened it, then goes back. */
    onDiscarded: () -> Unit = {},
) {
    val validator: CatalogueAddressValidator = if (kind == ServerType.Webdav) koinInject<WebdavAddressValidator>() else koinInject()
    val store: CatalogueAddStore = if (kind == ServerType.Webdav) koinInject<WebdavAddStore>() else koinInject()
    val flow = remember(initialAddress, initialNeedsAccount, initialUsername, kind) {
        CatalogueAddFlow(
            validator = validator,
            store = store,
            allowHttp = CatalogueHttpPolicy.allowHttp,
            initialAddress = initialAddress,
            // Most WebDAV servers need an account: it starts on.
            needsAccount = initialNeedsAccount || kind == ServerType.Webdav,
            username = initialUsername,
            kind = kind,
        )
    }
    CatalogueAddFormHost(flow, onBack, onCatalogueAdded, modifier, onDiscarded)
}

private fun CatalogueAddViewState.committing() = saving || addedSourceId != null

/** The add form around a [flow]: leaving it with typed input asks first, Keep editing and Discard put focus where the person was. */
@Composable
internal fun CatalogueAddFormHost(
    flow: CatalogueAddFlow,
    onBack: () -> Unit,
    onCatalogueAdded: (String) -> Unit,
    modifier: Modifier = Modifier,
    onDiscarded: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val kind = flow.kind
    val state by flow.state.collectAsState()
    DisposableEffect(flow) {
        onDispose { flow.cancel() }
    }
    LaunchedEffect(state.addedSourceId) {
        state.addedSourceId?.let(onCatalogueAdded)
    }
    // Leaving a form with typed input asks first (D10); a check that is running is cancelled first, and the form is then idle and still filled.
    val opened = remember(flow) { flow.state.value }
    val filled = state.differsFrom(opened)
    var asking by remember(flow) { mutableStateOf(false) }
    var leaving by remember(flow) { mutableStateOf<(() -> Unit)?>(null) }
    var kept by remember(flow) { mutableStateOf<(() -> Unit)?>(null) }
    var keepEditing by remember(flow) { mutableIntStateOf(0) }
    val announce = catalogueAnnouncementSender()
    val notAdded = stringResource(StringRes.catalogue_discard_form_done)
    // Once the save has started or committed, leaving neither cancels nor asks: the write ends in the success route or in the form's error.
    val committing = state.saving || state.addedSourceId != null
    val attemptLeave = {
        if (!flow.state.value.committing()) {
            flow.cancel()
            if (flow.state.value.differsFrom(opened)) { leaving = null; kept = null; asking = true } else onBack()
        }
    }
    val guard = LocalLeaveGuard.current
    DisposableEffect(guard, filled, committing, flow) {
        guard?.ask = if (filled || committing) { proceed, keep ->
            if (!asking && !flow.state.value.committing()) { flow.cancel(); leaving = proceed; kept = keep; asking = true }
            true
        } else null
        onDispose { guard?.ask = null }
    }
    if ((filled || committing) && !asking && state.dialog == null) {
        NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = attemptLeave)
    }
    CatalogueAddScreenContent(
        state = state,
        flow = flow,
        onBack = attemptLeave,
        modifier = modifier.onPreviewKeyEvent { event ->
            (event.type == KeyEventType.KeyDown && event.key == Key.Escape && !asking && state.dialog == null).also { if (it) attemptLeave() }
        },
        scope = scope,
        keepEditing = keepEditing,
    )
    if (asking) {
        DiscardPrompt(
            title = stringResource(if (kind == ServerType.Webdav) StringRes.catalogue_discard_webdav_title else StringRes.catalogue_discard_form_title),
            body = stringResource(StringRes.catalogue_discard_form_body),
            onKeep = { asking = false; leaving = null; kept?.invoke(); kept = null; keepEditing++ },
            onDiscard = {
                asking = false
                announce(notAdded)
                leaving?.invoke() ?: run { onDiscarded(); onBack() }
            },
        )
    }
    if (state.dialog != null) {
        CatalogueAddDialogs(state, flow, flow::dismissDialog, scope)
    }
}

@Composable
fun CatalogueSourcesContent(
    viewState: CatalogueSourcesViewState,
    onBack: () -> Unit,
    onDownloads: () -> Unit,
    onCatalogueClick: (CatalogueSourceRow) -> Unit,
    onPresetClick: (CataloguePreset) -> Unit,
    onPublicCatalogue: (String) -> Unit,
    onConnectClick: () -> Unit,
    modifier: Modifier,
    starterBooks: (@Composable () -> Unit)? = null,
) {
    val saved = viewState.catalogues.filter { it.config.type == ServerType.Opds }
    val available = viewState.presets.filterNot { preset -> saved.any { preset.matchesAddress(it.config.baseUrl) } }
    CentredPage {
        Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
            val large = downloadsUnderTitle(LocalDensity.current.fontScale, windowSize().width)
            val downloadsButton: @Composable () -> Unit = { DownloadsButton(viewState.activeOrFailedDownloads, onDownloads) }
            // At large text the button goes under the title, so the title keeps its width.
            EmberTopBar(
                title = stringResource(StringRes.add_books_free_row),
                onBack = onBack,
                actions = { if (!large) downloadsButton() },
            )
            if (large) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.End) { downloadsButton() }
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    // Wide windows: a centred 720 dp column; the whole width still scrolls.
                    .then(if (LocalWindowWidthClass.current != WindowWidthClass.Compact) {
                        Modifier.centredMaxWidth(contentMaxWidth)
                    } else Modifier),
            ) {
                val side = Modifier.padding(horizontal = 22.dp)
                Column(side) {
                    Spacer(Modifier.height(8.dp))
                    if (catalogueNeedsConnector()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(StringRes.catalogue_sources_connector_note),
                            style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp),
                            color = Ember.colors.ink,
                        )
                        GetConnectorButton(Modifier.padding(top = 8.dp))
                    }
                    Spacer(Modifier.height(22.dp))
                }
                if (saved.isNotEmpty()) Column(side) {
                    EmberSectionLabel(stringResource(StringRes.catalogue_saved_heading))
                    Spacer(Modifier.height(10.dp))
                    CatalogueCard {
                        saved.forEachIndexed { index, row ->
                            if (index > 0) EmberDivider()
                            val status = when {
                                !row.config.enabled -> StringRes.catalogue_status_off_title
                                row.account == CatalogueAccountState.SignInUnsupported -> StringRes.catalogue_status_unsupported_title
                                row.account == CatalogueAccountState.SignInNeeded -> StringRes.catalogue_status_sign_in_needed_title
                                else -> StringRes.catalogue_browse
                            }
                            ClickableCatalogueRow(row.config.name, row.host, row.config.name.take(1).uppercase(),
                                onClick = { onCatalogueClick(row) }, detail = stringResource(status))
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                Column(side) {
                    val (account, public) = available.partition { it.needsAccount }
                    listOf(StringRes.catalogue_sources_section_free to public, StringRes.catalogue_sources_account_required to account).forEach { (heading, presets) ->
                        if (presets.isNotEmpty()) {
                            EmberSectionLabel(stringResource(heading))
                            Spacer(Modifier.height(10.dp))
                            CatalogueCard {
                                presets.forEachIndexed { index, preset ->
                                    if (index > 0) EmberDivider()
                                    PresetRow(preset, Ember.colors.catalogueCovers.let { it[index % it.size] }) {
                                        if (preset.needsAccount) onPresetClick(preset) else onPublicCatalogue(preset.publicSourceId)
                                    }
                                }
                            }
                            Spacer(Modifier.height(18.dp))
                        }
                    }
                }
                starterBooks?.invoke()
                Column(side) {
                    EmberButton(
                        text = stringResource(StringRes.free_books_connect_link),
                        onClick = onConnectClick,
                        style = EmberButtonStyle.Text,
                        compact = true,
                    )
                    Spacer(Modifier.height(36.dp))
                }
            }
        }
    }
}

@Composable
private fun PresetRow(preset: CataloguePreset, tile: Color, onClick: () -> Unit) {
    ClickableCatalogueRow(
        title = preset.name,
        subtitle = preset.shortDescription,
        marker = preset.name.first().uppercase(),
        onClick = onClick,
        detail = presetRowDetail(catalogueNeedsConnector(), preset.needsAccount, preset.accountLabel),
        dimmed = catalogueNeedsConnector(),
        tile = tile,
        tileInk = Ember.colors.catalogueCoverInk,
    )
}

/** A preset row's note: the account line, or nothing in a browser without Parrot Connector, where the page's one notice says it (QA-BUG-2405). */
internal fun presetRowDetail(needsConnector: Boolean, needsAccount: Boolean, accountLabel: String): String? =
    accountLabel.takeIf { !needsConnector && needsAccount }

/** An added catalogue with no account: "Ready", or on a browser page without Parrot Connector what its downloads need. */
internal fun catalogueReadyText(needsConnector: Boolean): StringResource =
    if (needsConnector) StringRes.catalogue_preset_needs_connector else StringRes.catalogue_status_public

/** "Get Parrot Connector" beside a Connector note, where this browser has a store listing. */
@Composable
internal fun GetConnectorButton(modifier: Modifier = Modifier) {
    val url = catalogueConnectorStoreUrl() ?: return
    val uri = LocalUriHandler.current
    EmberButton(stringResource(StringRes.web_server_notice_get_connector_link), onClick = { runCatching { uri.openUri(url) } },
        modifier, style = EmberButtonStyle.Outline, compact = true)
}

/** A browser page reaches these catalogues only through Parrot Connector, so it says that instead. */
@Composable
internal fun presetAccessLabel(preset: CataloguePreset): String =
    if (catalogueNeedsConnector()) stringResource(StringRes.catalogue_preset_needs_connector) else preset.accountLabel

@Composable
internal fun ClickableCatalogueRow(
    title: String,
    subtitle: String,
    marker: String,
    onClick: () -> Unit,
    detail: String? = null,
    /** Greyed: the page says once why these rows cannot download yet. */
    dimmed: Boolean = false,
    detailColor: Color = Ember.colors.ink,
    modifier: Modifier = Modifier,
    /** Read instead of [detail], e.g. "Already added" for "✓ Added". */
    detailDescription: String? = null,
    tile: Color = Ember.colors.navActive,
    tileInk: Color = Ember.colors.navActiveContent,
) {
    // The design's catalogue row: 72dp, a 40dp initial tile, name 16 bold, description and note 13.
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 72.dp).alpha(if (dimmed) 0.55f else 1f).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier.size(40.dp).clipFill(tile, RoundedCornerShape(12.dp))
                .then(if (Ember.style.isEink) Modifier.border(2.dp, Ember.colors.line, RoundedCornerShape(12.dp)) else Modifier)
                .noSessionReplay().clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(marker, style = Ember.type.screenTitle.copy(fontSize = 20.sp, lineHeight = 24.sp), color = tileInk)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink)
            Text(subtitle, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Ember.colors.ink2)
            if (detail != null) {
                Text(
                    detail,
                    style = Ember.type.meta.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    color = detailColor,
                    modifier = if (detailDescription != null) Modifier.semantics { contentDescription = detailDescription } else Modifier,
                )
            }
        }
        EmberChevron()
    }
}

/** Wide windows: the sources list's 720 dp column (docs/web-before-release.txt item 55). */
@Composable
internal fun Modifier.readingColumn(): Modifier =
    if (LocalWindowWidthClass.current != WindowWidthClass.Compact) centredMaxWidth(contentMaxWidth) else this

@Composable
internal fun CatalogueCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clipFill(Ember.colors.surface, RoundedCornerShape(20.dp))
            .border(if (Ember.style.isEink) 2.dp else 1.dp, Ember.colors.line, RoundedCornerShape(20.dp)),
    ) { content() }
}

@Composable
internal fun EmberDivider() {
    HorizontalDivider(color = Ember.colors.line, thickness = if (Ember.style.isEink) 2.dp else 1.dp)
}

@Composable
fun PresetDetailScreen(
    preset: CataloguePreset,
    isChecking: Boolean,
    error: CatalogueAddError?,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onTerms: () -> Unit,
    modifier: Modifier,
) {
    CentredPage {
        Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
            EmberTopBar(title = "", onBack = onBack)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).readingColumn().padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.size(96.dp).clipFill(Ember.colors.navActive, RoundedCornerShape(26.dp)).noSessionReplay().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    Text(
                        preset.host.firstOrNull()?.uppercase() ?: preset.name.first().uppercase(),
                        style = Ember.type.screenTitle.copy(fontSize = 48.sp),
                        color = Ember.colors.navActiveContent,
                    )
                }
                Text(preset.name, style = Ember.type.screenTitle.copy(fontSize = 34.sp, lineHeight = 42.sp), color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
                Text(
                    presetAccessLabel(preset),
                    modifier = Modifier.clipFill(Ember.colors.navActive, CircleShape).padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    color = selectedRowText(Ember.colors),
                )
                if (catalogueNeedsConnector()) GetConnectorButton()
                Text(preset.description, style = Ember.type.meta.copy(fontSize = 17.sp, lineHeight = 25.sp), color = Ember.colors.ink)
                CatalogueCard {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Text(stringResource(StringRes.catalogue_address_label), style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.ink2)
                        Text(preset.host, style = Ember.type.meta.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink)
                    }
                    if (preset.termsUrl != null) {
                        EmberDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onTerms).padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(StringRes.catalogue_preset_terms_link, preset.name),
                                modifier = Modifier.weight(1f),
                                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                                color = Ember.colors.accentText,
                            )
                            Icon(Icons.Outlined.OpenInNew, contentDescription = null, tint = Ember.colors.accentText)
                        }
                    }
                }
                Text(
                    stringResource(StringRes.catalogue_preset_not_part_note, preset.name),
                    style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp),
                    color = Ember.colors.ink2,
                )
                Text(stringResource(StringRes.catalogue_preset_destination), style = Ember.type.meta, color = Ember.colors.ink)
                error?.let { CatalogueAddErrorLine(it) }
                Spacer(Modifier.height(12.dp))
            }
            EmberButton(
                text = stringResource(if (isChecking) StringRes.catalogue_add_checking else StringRes.catalogue_save_and_browse),
                onClick = onAdd,
                loading = isChecking,
                modifier = Modifier.readingColumn().fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 16.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
fun CatalogueAddScreenContent(
    state: CatalogueAddViewState,
    flow: CatalogueAddFlow,
    onBack: () -> Unit,
    modifier: Modifier,
    scope: kotlinx.coroutines.CoroutineScope,
    requestErrorFocus: Boolean = true,
    /** Counts the person's "Keep editing": focus returns to the field that had it, or to the address when none of the form's controls did. */
    keepEditing: Int = 0,
) {
    val addressFocusRequester = remember { FocusRequester() }
    LaunchedEffect(state.focusAddress) {
        if (requestErrorFocus && state.focusAddress) addressFocusRequester.requestFocus()
    }
    var formHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(keepEditing) {
        if (keepEditing > 0 && !formHasFocus) runCatching { addressFocusRequester.requestFocus() }
    }
    // Remove account details: the fields close, and focus goes to the button that takes their place.
    val addAccountFocus = remember { FocusRequester() }
    var accountRemoved by remember { mutableIntStateOf(0) }
    LaunchedEffect(accountRemoved) { if (accountRemoved > 0) runCatching { addAccountFocus.requestFocus() } }
    val announce = catalogueAnnouncementSender()
    val accountRemovedText = stringResource(StringRes.catalogue_account_removed_from_form)
    // The web gives the account's two fields to the browser's password manager as a real form.
    val credentialForm = rememberCredentialForm(
        username = state.username,
        onUsernameChange = flow::updateUsername,
        password = state.password,
        onPasswordChange = flow::updatePassword,
        onSubmit = { if (state.isEditable && state.address.isNotBlank()) scope.launch { flow.submit() } },
    )
    val webdav = flow.kind == ServerType.Webdav
    val accountInView = remember { BringIntoViewRequester() }
    val accountScope = rememberCoroutineScope()
    CentredPage {
        Column(modifier.fillMaxSize().background(Ember.colors.bg).imePadding()) {
            EmberTopBar(
                title = stringResource(if (webdav) StringRes.webdav_add_title else StringRes.catalogue_add_title),
                onBack = onBack,
                titleMaxLines = 2, // "WebDAV-Server hinzufügen" is cut at font scale 1.3 on one line
            )
            Column(
                modifier = Modifier.weight(1f).onFocusChanged { formHasFocus = it.hasFocus }.verticalScroll(rememberScrollState()).formColumn().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                val credentialError = state.needsAccount && state.error == CatalogueAddError.WrongCredentials
                val signInNeeded = state.error == CatalogueAddError.SignInNeeded
                val addressError = state.error.takeUnless { credentialError || signInNeeded }
                EmberTextField(
                    value = state.address,
                    onValueChange = flow::updateAddress,
                    label = stringResource(if (webdav) StringRes.webdav_address_label else StringRes.catalogue_add_address_label),
                    helperText = stringResource(if (webdav) StringRes.webdav_address_helper else StringRes.catalogue_add_address_helper_v2),
                    isError = addressError != null || state.addressProblem != null,
                    errorText = addressError?.let { addErrorMessage(it, flow.kind) } ?: state.addressProblem?.let { stringResource(addressProblemText(it)) },
                    enabled = state.isEditable,
                    modifier = Modifier.focusRequester(addressFocusRequester),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (state.isEditable && state.address.isNotBlank()) scope.launch { flow.submit() } }),
                )
                if (webdav) {
                    // toggleable: TalkBack reads title and helper, then "on"/"off" in the device's language.
                    Row(
                        modifier = Modifier.fillMaxWidth().toggleable(value = state.needsAccount, enabled = state.isEditable, role = Role.Switch, onValueChange = flow::updateNeedsAccount),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(StringRes.catalogue_needs_account), style = Ember.type.meta.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink)
                            Text(stringResource(if (webdav) StringRes.webdav_needs_account_helper else StringRes.catalogue_needs_account_helper), style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp), color = Ember.colors.ink2)
                        }
                        EmberSwitch(checked = state.needsAccount)
                    }
                } else if (!state.needsAccount) {
                    EmberButton(
                        text = stringResource(StringRes.catalogue_add_account_optional),
                        onClick = { flow.updateNeedsAccount(true) },
                        style = EmberButtonStyle.Text,
                        enabled = state.isEditable,
                        modifier = Modifier.focusRequester(addAccountFocus),
                    )
                }
                if (signInNeeded) {
                    Text(
                        if (webdav) addErrorMessage(CatalogueAddError.SignInNeeded, flow.kind) else stringResource(StringRes.catalogue_add_asks_account),
                        style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold),
                        color = Ember.colors.ink,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (state.needsAccount) CredentialFormArea(credentialForm) {
                    Row(
                        // The pinned Add button and the keyboard leave a short scroll area: once the keyboard is up, bring both fields clear of the button (QA-BUG-0644).
                        modifier = Modifier.bringIntoViewRequester(accountInView).onFocusChanged { if (it.hasFocus) accountScope.launch { delay(300); accountInView.bringIntoView() } },
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        EmberTextField(
                            value = state.username,
                            onValueChange = flow::updateUsername,
                            label = stringResource(StringRes.catalogue_username),
                            modifier = Modifier.weight(1f),
                            enabled = state.isEditable,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                            webInput = CredentialInput.Username,
                        )
                        CataloguePasswordField(
                            value = state.password,
                            onValueChange = flow::updatePassword,
                            modifier = Modifier.weight(1f),
                            enabled = state.isEditable,
                            error = credentialError,
                            errorText = if (credentialError) addErrorMessage(CatalogueAddError.WrongCredentials, flow.kind) else null,
                        )
                    }
                }
                if (state.needsAccount) {
                    Text(stringResource(if (webdav) StringRes.webdav_password_helper else StringRes.catalogue_password_helper), style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Ember.colors.ink2)
                }
                // WebDAV turns its account off with the switch; an OPDS catalogue's fields look mandatory once open, so they get a way out.
                if (!webdav && state.needsAccount) {
                    EmberButton(
                        text = stringResource(StringRes.catalogue_remove_account_details),
                        onClick = { flow.removeAccountDetails(); accountRemoved++; announce(accountRemovedText) },
                        style = EmberButtonStyle.Text,
                        enabled = state.isEditable,
                    )
                }
                // A catalogue behind a login proxy can be added: the headers go with the check and are saved with it.
                com.retro99.catalogue.ui.access.ServerAccessSection(
                    type = flow.kind,
                    mainAddress = state.address,
                    headers = state.headers,
                    localAddress = state.localAddress,
                    collapsible = true,
                    enabled = state.isEditable,
                    embedded = true,
                    onSaveHeaders = { flow.updateAccess(it, state.localAddress) },
                    onSaveLocalAddress = { flow.updateAccess(state.headers, it) },
                )
                Spacer(Modifier.height(10.dp))
            }
            val checking = state.phase != CatalogueAddPhase.Idle
            val addressMissing = state.address.isBlank()
            EmberButton(
                text = stringResource(
                    when {
                        state.phase == CatalogueAddPhase.SigningIn -> StringRes.catalogue_add_signing_in
                        checking -> StringRes.catalogue_add_checking
                        webdav -> StringRes.webdav_add_button
                        else -> StringRes.catalogue_add_catalogue
                    },
                ),
                onClick = { credentialForm.submit() },
                enabled = state.isEditable && !addressMissing,
                loading = checking,
                modifier = Modifier.readingColumn().fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = if (addressMissing) 4.dp else 16.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            )
            if (addressMissing) {
                Text(
                    stringResource(if (webdav) StringRes.webdav_add_needs_address else StringRes.catalogue_add_needs_address),
                    style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = Ember.colors.ink2,
                    modifier = Modifier.readingColumn().fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 16.dp),
                )
            }
        }
    }
}

@Composable
internal fun CataloguePasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: Boolean = false,
    errorText: String? = null,
    focusRequester: FocusRequester? = null,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    val passwordLabel = stringResource(StringRes.catalogue_password)
    LaunchedEffect(error, focusRequester) {
        if (error && focusRequester != null) focusRequester.requestFocus()
    }
    if (LocalCredentialInputs.current == null) {
        // Off the web the password is an EmberTextField like the username beside it: one outline and label (QA-BUG-2279).
        val showLabel = stringResource(if (passwordVisible) StringRes.login_hide_password else StringRes.login_show_password)
        EmberTextField(
            value = value,
            onValueChange = onValueChange,
            label = passwordLabel,
            modifier = modifier.then(if (focusRequester == null) Modifier else Modifier.focusRequester(focusRequester)),
            enabled = enabled,
            isError = error,
            errorText = errorText.takeIf { error },
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            trailing = {
                EmberTooltip(showLabel) {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = showLabel, tint = Ember.colors.ink2)
                    }
                }
            },
        )
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The same label as every EmberTextField (QA-BUG-2279: one field style in this form).
        Text(
            stringResource(StringRes.catalogue_password),
            style = Ember.type.meta.copy(fontSize = 13.sp),
            color = Ember.colors.ink2,
        )
        // Set by the web's input only: Android and iPhone draw no focus outline on this field.
        var focused by remember { mutableStateOf(false) }
        val textStyle = Ember.type.meta.copy(fontSize = 15.sp, color = Ember.colors.ink)
        val decoration: @Composable (@Composable () -> Unit) -> Unit = { inner ->
            Box(
                modifier = Modifier.fillMaxWidth().height(52.dp).clipFill(Ember.colors.surface, RoundedCornerShape(16.dp))
                    .border(if (error || focused || Ember.style.isEink) 2.dp else 1.dp, if (error) Ember.colors.destructive else if (focused) Ember.colors.accent else Ember.colors.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(stringResource(StringRes.catalogue_password), color = Ember.colors.ink2, style = Ember.type.meta.copy(fontSize = 15.sp))
                        inner()
                    }
                    val passwordLabel = stringResource(if (passwordVisible) StringRes.login_hide_password else StringRes.login_show_password)
                    EmberTooltip(passwordLabel) {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = passwordLabel,
                                tint = Ember.colors.ink2,
                            )
                        }
                    }
                }
            }
        }
        val credentialInputs = LocalCredentialInputs.current
        // On the web, inside a CredentialFormArea: the form's HTML password input.
        if (credentialInputs != null) decoration {
            credentialInputs.Slot(
                input = CredentialInput.Password,
                label = passwordLabel,
                style = textStyle,
                background = Ember.colors.surface,
                enabled = enabled,
                isError = error,
                passwordVisible = passwordVisible,
                placeholder = stringResource(StringRes.catalogue_password),
                placeholderColor = Ember.colors.ink2,
                focusRequester = focusRequester,
                onFocusChanged = { focused = it },
                modifier = Modifier.fillMaxWidth().height(46.dp),
            )
        } else BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = textStyle,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            cursorBrush = SolidColor(Ember.colors.accent),
            modifier = Modifier.noSessionReplay().fillMaxWidth().height(52.dp)
                .then(if (focusRequester == null) Modifier else Modifier.focusRequester(focusRequester))
                .semantics { contentDescription = passwordLabel },
            decorationBox = decoration,
        )
        if (error && errorText != null) Text(errorText, color = Ember.colors.destructive, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogueSignInSheet(
    preset: CataloguePreset,
    state: CatalogueAddViewState,
    flow: CatalogueAddFlow,
    onDismiss: () -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
    deviceName: String = catalogueDeviceName(),
    requestErrorFocus: Boolean = true,
) {
    val passwordFocusRequester = remember { FocusRequester() }.takeIf { requestErrorFocus }
    // The web gives the two fields to the browser's password manager as a real form.
    val credentialForm = rememberCredentialForm(
        username = state.username,
        onUsernameChange = flow::updateUsername,
        password = state.password,
        onPasswordChange = flow::updatePassword,
        onSubmit = { if (state.isEditable) scope.launch { flow.submit(name = preset.name) } },
    )
    EmberBottomSheet(onDismiss = onDismiss, dismissOnClickOutside = false) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().padding(horizontal = 22.dp).padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(StringRes.catalogue_sign_in_title, preset.name), style = Ember.type.screenTitle.copy(fontSize = 25.sp, lineHeight = 31.sp), color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
            Text(stringResource(StringRes.catalogue_sign_in_body, deviceName), style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp), color = Ember.colors.ink2)
            CredentialFormArea(credentialForm, spacing = 14.dp, inPopup = true) {
                EmberTextField(
                    value = state.username,
                    onValueChange = flow::updateUsername,
                    label = stringResource(StringRes.catalogue_username),
                        enabled = state.isEditable,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    webInput = CredentialInput.Username,
                )
                CataloguePasswordField(
                    value = state.password,
                    onValueChange = flow::updatePassword,
                    enabled = state.isEditable,
                    error = state.error == CatalogueAddError.WrongCredentials,
                    errorText = state.error?.let { addErrorMessage(it) }.takeIf { state.error == CatalogueAddError.WrongCredentials },
                    focusRequester = passwordFocusRequester,
                )
            }
            Text(stringResource(StringRes.catalogue_password_helper), style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Ember.colors.ink2)
            val signingIn = state.phase != CatalogueAddPhase.Idle
            EmberButton(
                text = stringResource(if (signingIn) StringRes.catalogue_add_signing_in else StringRes.catalogue_sign_in),
                onClick = { credentialForm.submit() },
                enabled = state.isEditable,
                loading = signingIn,
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
fun CatalogueAddDialogs(
    state: CatalogueAddViewState,
    flow: CatalogueAddFlow,
    onDismiss: () -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
    deviceName: String = catalogueDeviceName(),
) {
    val address = state.address
    val host = address.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?').ifBlank { "this catalogue" }
    when (state.dialog) {
        CatalogueAddDialog.TryHttp -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_try_http_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_try_http_body)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.catalogue_go_back), EmberDialogActionStyle.Main, onClick = onDismiss),
                EmberDialogAction(stringResource(StringRes.catalogue_try_http_action), onClick = { scope.launch { flow.tryWithoutEncryption() } }),
            ),
        ) { DialogAddress(address) }
        CatalogueAddDialog.SaveUnreachable -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.address_unreachable_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.address_unreachable_body)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.catalogue_go_back), EmberDialogActionStyle.Main, onClick = onDismiss),
                EmberDialogAction(stringResource(StringRes.address_unreachable_save), onClick = { scope.launch { flow.confirmSaveUnreachable() } }),
            ),
        ) { DialogAddress(address) }
        CatalogueAddDialog.HttpWarning -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_http_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_http_body)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.catalogue_go_back), EmberDialogActionStyle.Main, onClick = onDismiss),
                EmberDialogAction(stringResource(StringRes.catalogue_add_anyway), onClick = { scope.launch { flow.confirmHttp() } }),
            ),
        ) { DialogAddress(address) }
        CatalogueAddDialog.HttpBlocked -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_http_blocked_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_http_blocked_body, deviceName)),
            actions = listOf(EmberDialogAction(stringResource(StringRes.catalogue_ok), EmberDialogActionStyle.Main, onClick = flow::confirmDialogPrimary)),
        ) { DialogAddress(address) }
        CatalogueAddDialog.PasswordHttp -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_password_http_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_password_http_body)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.catalogue_change_address), onClick = flow::changeAddress),
                EmberDialogAction(stringResource(StringRes.catalogue_add_without_account), EmberDialogActionStyle.Main, onClick = { scope.launch { flow.addWithoutAccount() } }),
            ),
        ) { DialogAddress(address) }
        CatalogueAddDialog.PasswordHttpLocal -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_password_http_local_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(if (isLocalNetworkName(ServerAddress.host(address).orEmpty())) StringRes.catalogue_password_http_local_name_body else StringRes.catalogue_password_http_local_body)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.catalogue_go_back), EmberDialogActionStyle.Main, onClick = onDismiss),
                EmberDialogAction(stringResource(StringRes.catalogue_password_http_local_action), onClick = { scope.launch { flow.confirmPasswordHttpLocal() } }),
            ),
        ) { DialogAddress(address) }
        CatalogueAddDialog.PasswordHttpBlocked -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_password_http_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_password_http_blocked_body)),
            actions = listOf(EmberDialogAction(stringResource(StringRes.catalogue_change_address), EmberDialogActionStyle.Main, onClick = flow::changeAddress)),
        ) { DialogAddress(address) }
        CatalogueAddDialog.Certificate -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_certificate_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_certificate_body, host)),
            actions = listOf(EmberDialogAction(stringResource(StringRes.catalogue_go_back), EmberDialogActionStyle.Main, onClick = flow::confirmDialogPrimary)),
        )
        CatalogueAddDialog.Unsupported -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_status_unsupported_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_unsupported_sign_in_body)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.catalogue_cancel), onClick = onDismiss),
                EmberDialogAction(stringResource(StringRes.catalogue_add_without_account), EmberDialogActionStyle.Main, onClick = { scope.launch { flow.addWithoutAccount() } }),
            ),
        )
        CatalogueAddDialog.UnsupportedBlocked -> EmberDialog(
            onDismissRequest = onDismiss,
            title = stringResource(StringRes.catalogue_unsupported_blocked_title),
            body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.catalogue_unsupported_blocked_body)),
            actions = listOf(EmberDialogAction(stringResource(StringRes.catalogue_go_back), EmberDialogActionStyle.Main, onClick = flow::confirmDialogPrimary)),
        )
        null -> Unit
    }
}

@Composable
private fun DialogAddress(address: String) {
    Text(address, style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink, maxLines = 4, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun CatalogueAddErrorLine(error: CatalogueAddError) {
    Text(
        addErrorMessage(error),
        style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
        color = Ember.colors.destructive,
        // It appears after "Add" without a screen change.
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun addErrorMessage(error: CatalogueAddError, kind: ServerType = ServerType.Opds): String = if (kind == ServerType.Webdav) when (error) {
    CatalogueAddError.WebPage -> stringResource(StringRes.webdav_error_web_page)
    CatalogueAddError.Unreachable -> stringResource(StringRes.webdav_error_unreachable)
    CatalogueAddError.NotCatalogue -> stringResource(StringRes.webdav_error_not_server)
    CatalogueAddError.Forbidden -> stringResource(StringRes.webdav_error_forbidden)
    CatalogueAddError.ServerTrouble -> stringResource(StringRes.webdav_error_server_trouble)
    CatalogueAddError.SignInNeeded -> stringResource(StringRes.webdav_error_sign_in_needed)
    CatalogueAddError.WrongCredentials -> stringResource(StringRes.webdav_error_wrong_credentials)
    CatalogueAddError.DuplicateAddress -> stringResource(StringRes.webdav_error_duplicate)
    CatalogueAddError.SaveFailed -> stringResource(StringRes.webdav_error_save_failed)
} else when (error) {
    CatalogueAddError.WebPage -> stringResource(StringRes.catalogue_add_error_web_page)
    CatalogueAddError.Unreachable -> stringResource(StringRes.catalogue_add_error_unreachable)
    CatalogueAddError.NotCatalogue -> stringResource(StringRes.catalogue_add_error_invalid)
    CatalogueAddError.Forbidden -> stringResource(StringRes.catalogue_add_error_forbidden)
    CatalogueAddError.ServerTrouble -> stringResource(StringRes.catalogue_add_error_server_trouble)
    CatalogueAddError.SignInNeeded -> stringResource(StringRes.catalogue_add_error_sign_in_needed)
    CatalogueAddError.WrongCredentials -> stringResource(StringRes.catalogue_add_error_wrong_credentials)
    CatalogueAddError.DuplicateAddress -> stringResource(StringRes.catalogue_add_error_duplicate)
    CatalogueAddError.SaveFailed -> stringResource(StringRes.catalogue_add_error_save_failed)
}

/** The Downloads button goes under the title at large text and in a narrow window, so the title keeps its width. */
internal fun downloadsUnderTitle(fontScale: Float, width: androidx.compose.ui.unit.Dp): Boolean = fontScale > 1.3f || width < 360.dp

private fun addressProblemText(problem: AddressProblem) = when (problem) {
    AddressProblem.HasSpaces -> StringRes.catalogue_address_problem_spaces
    AddressProblem.WrongScheme -> StringRes.catalogue_address_problem_scheme
    AddressProblem.NoHost -> StringRes.catalogue_address_problem_no_host
}
