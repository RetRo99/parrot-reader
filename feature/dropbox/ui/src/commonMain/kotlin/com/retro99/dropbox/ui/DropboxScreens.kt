package com.retro99.dropbox.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.first
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import com.retro99.base.ui.compose.CentredPage
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.windowSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.clipFill
import com.retro99.server.dropbox.DropboxFolder
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * The whole add or reconnect flow: the explanation and sign-in, then the folder picker. [pickServerId]
 * starts at the picker (Change folder, Choose a folder); [reconnectServerId] signs in again for that server.
 */
@Composable
fun DropboxFlow(
    onClose: () -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    reconnectServerId: String? = null,
    pickServerId: String? = null,
    /** Opened from the audio offer's Turn on: audio wording, sharing goes on after the sign-in, no book folder to pick. */
    forAudio: Boolean = false,
    picker: @Composable (serverId: String, onBack: () -> Unit, onChosen: () -> Unit, onReconnect: () -> Unit, reloadKey: Int) -> Unit =
        { id, back, chosen, reconnect, key -> DropboxPickerScreen(id, back, chosen, reconnect, key, modifier) },
    connect: @Composable (reconnectServerId: String?, onBack: () -> Unit, onConnected: (String, Boolean) -> Unit) -> Unit =
        { id, back, connected -> DropboxConnectScreen(id, back, connected, modifier, forAudio) },
) {
    var picking by rememberSaveable { mutableStateOf(pickServerId) }
    // The picker found the sign-in expired: it signs in again for its server, then lists the folders again.
    var reconnectingFromPicker by rememberSaveable { mutableStateOf(false) }
    var reloads by rememberSaveable { mutableStateOf(0) }
    val serverId = picking
    if (serverId != null && !reconnectingFromPicker) {
        picker(serverId, onClose, onFinished, { reconnectingFromPicker = true }, reloads)
    } else {
        connect(
            if (reconnectingFromPicker) serverId else reconnectServerId,
            if (reconnectingFromPicker) { { reconnectingFromPicker = false } } else onClose,
        ) { id, reconnected ->
            when {
                reconnectingFromPicker -> { reconnectingFromPicker = false; picking = id; reloads++ }
                reconnected || forAudio -> onFinished()
                else -> picking = id
            }
        }
    }
}

@Composable
fun DropboxConnectScreen(
    reconnectServerId: String?,
    onBack: () -> Unit,
    onConnected: (serverId: String, reconnected: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    forAudio: Boolean = false,
) {
    val viewModel = koinViewModel<DropboxConnectViewModel> { parametersOf(reconnectServerId, forAudio) }
    val state by viewModel.state.collectAsState()
    val uri = LocalUriHandler.current
    DropboxConnectContent(
        state = state,
        onBack = onBack,
        onContinue = { viewModel.continueToDropbox({ uri.openUri(it) }, onConnected) },
        onCancel = viewModel::cancel,
        onTryAgain = viewModel::tryAgain,
        onUseOtherAccount = { viewModel.dismissOtherAccount(); viewModel.continueToDropbox({ uri.openUri(it) }, onConnected, replaceAccount = true) },
        onDismissOtherAccount = viewModel::dismissOtherAccount,
        modifier = modifier,
        forAudio = forAudio,
    )
}

@Composable
fun DropboxConnectContent(
    state: DropboxConnectState,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
    onTryAgain: () -> Unit,
    onUseOtherAccount: () -> Unit,
    onDismissOtherAccount: () -> Unit,
    modifier: Modifier = Modifier,
    forAudio: Boolean = false,
) {
    CentredPage {
        Column(modifier.fillMaxSize().clipFill(Ember.colors.bg, RoundedCornerShape(0.dp))) {
            EmberTopBar(title = stringResource(StringRes.dropbox_ask_title), onBack = onBack, horizontalPadding = 8.dp)
            // The scroll area spans the page; its column centres under the title (CentredPage, centredMaxWidth).
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Column(Modifier.centredMaxWidth(600.dp).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    when (state.step) {
                        DropboxConnectStep.Explain -> if (forAudio) ExplainAudio(onContinue) else Explain(onContinue)
                        DropboxConnectStep.Waiting -> Notice(StringRes.dropbox_wait_title, StringRes.dropbox_wait_body, StringRes.dropbox_cancel, onCancel, EmberButtonStyle.Outline)
                        DropboxConnectStep.Finishing -> Notice(StringRes.dropbox_finishing_title, StringRes.dropbox_finishing_body)
                        DropboxConnectStep.Refused -> Notice(StringRes.dropbox_refused_title, StringRes.dropbox_refused_body, StringRes.dropbox_try_again, onTryAgain)
                        DropboxConnectStep.TimedOut -> Notice(StringRes.dropbox_timeout_title, StringRes.dropbox_timeout_body, StringRes.dropbox_try_again, onTryAgain)
                        DropboxConnectStep.Offline -> Notice(StringRes.dropbox_offline_title, StringRes.dropbox_offline_body, StringRes.dropbox_try_again, onTryAgain)
                        DropboxConnectStep.Failed -> Notice(StringRes.dropbox_failed_title, StringRes.dropbox_failed_body, StringRes.dropbox_try_again, onTryAgain)
                    }
                }
            }
        }
    }
    if (state.otherAccount) {
        EmberDialog(
            onDismissRequest = onDismissOtherAccount,
            title = stringResource(StringRes.dropbox_other_title),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.dropbox_cancel), onClick = onDismissOtherAccount),
                EmberDialogAction(stringResource(StringRes.dropbox_other_use), EmberDialogActionStyle.Main, onClick = onUseOtherAccount),
            ),
            body = AnnotatedString(stringResource(StringRes.dropbox_other_body)),
        ) { EmberDialogBody(stringResource(StringRes.dropbox_other_untouched)) }
    }
}

/** The connect page when it was reached from the audio offer: about audio, no books and no folder. */
@Composable
private fun ExplainAudio(onContinue: () -> Unit) {
    val colors = Ember.colors
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DropboxLogoTile()
        Text(
            stringResource(StringRes.dropbox_ask_audio_lead),
            style = Ember.type.cardTitle.copy(fontSize = 20.sp, lineHeight = 26.sp),
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
    }
    Text(stringResource(StringRes.dropbox_ask_audio_point), style = Ember.type.meta.copy(fontSize = 15.sp), color = colors.ink)
    Text(stringResource(StringRes.dropbox_ask_warning), style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2)
    EmberButton(stringResource(StringRes.dropbox_ask_continue), onContinue, Modifier.fillMaxWidth())
    Text(stringResource(StringRes.dropbox_ask_fine_print), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
}

@Composable
private fun Explain(onContinue: () -> Unit) {
    val colors = Ember.colors
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DropboxLogoTile()
        Text(
            stringResource(StringRes.dropbox_ask_lead),
            style = Ember.type.cardTitle.copy(fontSize = 20.sp, lineHeight = 26.sp),
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
    }
    listOf(StringRes.dropbox_ask_point_1, StringRes.dropbox_ask_point_2, StringRes.dropbox_ask_short_3)
        .forEach { Text(stringResource(it), style = Ember.type.meta.copy(fontSize = 15.sp), color = colors.ink) }
    // The detail is one tap away: the one decision, Continue, is not buried under small print.
    var more by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { more = !more },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.dropbox_ask_more), style = Ember.type.meta.copy(fontSize = 15.sp), color = colors.ink, fontWeight = FontWeight.Bold)
            Text(stringResource(StringRes.dropbox_ask_more_hint), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
        }
        EmberChevron()
    }
    if (more) {
        listOf(StringRes.dropbox_ask_point_3, StringRes.dropbox_ask_point_4, StringRes.dropbox_ask_point_5, StringRes.dropbox_ask_audio)
            .forEach { Text(stringResource(it), style = Ember.type.meta.copy(fontSize = 15.sp), color = colors.ink) }
        Text(stringResource(StringRes.dropbox_ask_permission), style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2)
        Text(stringResource(StringRes.dropbox_ask_warning), style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2)
    }
    EmberButton(stringResource(StringRes.dropbox_ask_continue), onContinue, Modifier.fillMaxWidth())
    Text(stringResource(StringRes.dropbox_ask_fine_print), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
}

@Composable
private fun Notice(
    title: StringResource,
    body: StringResource,
    action: StringResource? = null,
    onAction: () -> Unit = {},
    style: EmberButtonStyle = EmberButtonStyle.Primary,
) {
    val colors = Ember.colors
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = Ember.type.cardTitle.copy(fontSize = 20.sp, lineHeight = 26.sp), color = colors.ink)
        Text(stringResource(body), style = Ember.type.meta.copy(fontSize = 15.sp), color = colors.ink2)
    }
    if (action != null) EmberButton(stringResource(action), onAction, Modifier.fillMaxWidth(), style = style)
}

/** The stand-in mark until the owner supplies Dropbox's official one: `ink` on a `nav-active` tile, 2dp outline on e-ink. */
@Composable
fun DropboxLogoTile(modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(12.dp)
    val description = stringResource(StringRes.dropbox_logo_description)
    Box(
        modifier.size(44.dp).clipFill(if (Ember.style.isEink) colors.bg else colors.navActive, shape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.ink, shape) else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val ink = colors.ink
        Canvas(Modifier.size(24.dp)) {
            fun diamond(cx: Float, cy: Float) = drawPath(
                Path().apply {
                    moveTo(cx, cy - size.height * 0.2f); lineTo(cx + size.width * 0.2f, cy)
                    lineTo(cx, cy + size.height * 0.2f); lineTo(cx - size.width * 0.2f, cy); close()
                },
                ink,
            )
            diamond(size.width * 0.25f, size.height * 0.3f); diamond(size.width * 0.75f, size.height * 0.3f)
            diamond(size.width * 0.25f, size.height * 0.7f); diamond(size.width * 0.75f, size.height * 0.7f)
            drawCircle(ink, size.width * 0.06f, Offset(size.width * 0.5f, size.height * 0.5f))
        }
    }
}

@Composable
fun DropboxPickerScreen(
    serverId: String,
    onBack: () -> Unit,
    onChosen: () -> Unit,
    onReconnect: () -> Unit,
    reloadKey: Int,
    modifier: Modifier = Modifier,
) {
    val viewModel = koinViewModel<DropboxPickerViewModel> { parametersOf(serverId) }
    val state by viewModel.state.collectAsState()
    LaunchedEffect(reloadKey) { if (reloadKey > 0) viewModel.load() }
    // System back goes up one folder; at the top it leaves, as before.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = !state.atTop,
        onBackCompleted = { viewModel.up() },
    )
    DropboxPickerContent(
        state = state,
        onBack = { if (!viewModel.up()) onBack() },
        onOpen = viewModel::open,
        onUse = { viewModel.choose(); onChosen() },
        onRetry = viewModel::load,
        onReconnect = onReconnect,
        onUpTo = viewModel::upTo,
        modifier = modifier,
    )
}

@Composable
fun DropboxPickerContent(
    state: DropboxPickerState,
    onBack: () -> Unit,
    onOpen: (DropboxFolder) -> Unit,
    onUse: () -> Unit,
    onRetry: () -> Unit,
    onReconnect: () -> Unit,
    onUpTo: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val root = stringResource(StringRes.dropbox_name)
    val listing = state.listing
    // A short window (phone sideways) drops the hint and the foot; the button moves up into the header.
    val short = windowSize().height < 480.dp
    val loaded = listing is DropboxPickerListing.Loaded
    val hasChoice = loaded || listing == DropboxPickerListing.Loading
    val useLabel = stringResource(if (state.atTop) StringRes.dropbox_pick_use_root else StringRes.dropbox_pick_use)
    val useStyle = if (state.atTop) EmberButtonStyle.Outline else EmberButtonStyle.Primary
    CentredPage {
        Column(modifier.fillMaxSize().clipFill(colors.bg, RoundedCornerShape(0.dp))) {
            EmberTopBar(
                title = stringResource(StringRes.dropbox_pick_title),
                onBack = onBack,
                actions = { if (short && hasChoice) EmberButton(useLabel, onUse, style = useStyle, enabled = loaded, compact = true) },
            )
            // Scroll area and bars span the page; their content centres under the title (CentredPage, centredMaxWidth).
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.centredMaxWidth(contentMaxWidth)) { DropboxPickerPath(listOf(root) + state.trail.map { it.name }, onUpTo) }
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Column(Modifier.centredMaxWidth(contentMaxWidth)) {
                            if (hasChoice && !short) {
                                Text(
                                    stringResource(StringRes.dropbox_pick_hint),
                                    style = Ember.type.meta.copy(fontSize = 15.sp),
                                    color = colors.ink2,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                                )
                            }
                            val label = stringResource(if (state.atTop) StringRes.dropbox_pick_label_root else StringRes.dropbox_pick_label_inside)
                            when (listing) {
                                DropboxPickerListing.Loading -> {
                                    EmberSectionHeader(label, topPadding = 8.dp)
                                    EmberGroupCard {
                                        EmberSettingRow(
                                            title = stringResource(StringRes.dropbox_pick_loading),
                                            subtitle = null,
                                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                            icon = Icons.Outlined.Folder,
                                        )
                                    }
                                }
                                DropboxPickerListing.Failed -> PickerBox(
                                    StringRes.dropbox_pick_error_title, StringRes.dropbox_pick_error_body, StringRes.dropbox_try_again, onRetry,
                                )
                                DropboxPickerListing.Reconnect -> PickerBox(
                                    StringRes.dropbox_reconnect_title, StringRes.dropbox_reconnect_body, StringRes.dropbox_reconnect, onReconnect,
                                )
                                is DropboxPickerListing.Loaded -> if (listing.folders.isEmpty()) {
                                    EmberEmptyState(
                                        title = stringResource(StringRes.dropbox_pick_empty_title),
                                        message = stringResource(if (state.atTop) StringRes.dropbox_pick_empty_body_root else StringRes.dropbox_pick_empty_body),
                                        icon = Icons.Outlined.FolderOpen,
                                    )
                                } else {
                                    EmberSectionHeader(label, topPadding = 8.dp)
                                    EmberGroupCard {
                                        listing.folders.forEachIndexed { i, folder ->
                                            if (i > 0) EmberRowDivider()
                                            val open = stringResource(StringRes.dropbox_pick_open_folder, folder.name)
                                            EmberSettingRow(
                                                title = folder.name,
                                                subtitle = null,
                                                modifier = Modifier.semantics { contentDescription = open },
                                                icon = Icons.Outlined.Folder,
                                                onClick = { onOpen(folder) },
                                                trailing = { EmberChevron() },
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                    if (hasChoice && !short) {
                        HorizontalDivider(Modifier.centredMaxWidth(contentMaxWidth), thickness = Ember.style.border, color = colors.line)
                        Column(Modifier.centredMaxWidth(contentMaxWidth).padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 16.dp)) {
                            Text(
                                if (state.atTop) stringResource(StringRes.dropbox_pick_root_note)
                                else stringResource(StringRes.dropbox_pick_folder_note, state.choice?.name.orEmpty()),
                                style = Ember.type.meta.copy(fontSize = 14.sp),
                                color = colors.ink2,
                            )
                            Spacer(Modifier.height(10.dp))
                            EmberButton(useLabel, onUse, Modifier.fillMaxWidth(), style = useStyle, enabled = loaded)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerBox(title: StringResource, message: StringResource, action: StringResource, onAction: () -> Unit) {
    EmberMessageBox(
        message = stringResource(message),
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        title = stringResource(title),
        isError = true,
    ) {
        Spacer(Modifier.height(10.dp))
        EmberButton(stringResource(action), onAction, style = EmberButtonStyle.Outline, compact = true)
    }
}

/** The path, pinned: a button per parent, the current folder as plain bold text; it ends scrolled to the current folder. */
@Composable
private fun DropboxPickerPath(names: List<String>, onUpTo: (Int) -> Unit) {
    val colors = Ember.colors
    val scroll = rememberScrollState()
    // No animation: the row is just at its end (E-ink).
    LaunchedEffect(names) { scroll.scrollTo(snapshotFlow { scroll.maxValue }.first { it > 0 }) }
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).horizontalScroll(scroll).padding(start = 8.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        names.forEachIndexed { i, name ->
            if (i > 0) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp), tint = colors.ink2)
            if (i == names.lastIndex) {
                val current = stringResource(StringRes.dropbox_pick_current, name)
                Text(
                    name,
                    style = Ember.type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp).padding(horizontal = 12.dp).semantics { contentDescription = current },
                )
            } else {
                val go = stringResource(if (i == names.lastIndex - 1) StringRes.dropbox_pick_go_up_to else StringRes.dropbox_pick_go_to, name)
                EmberButton(
                    name,
                    { onUpTo(i - 1) },
                    Modifier.widthIn(max = 200.dp).semantics { contentDescription = go },
                    style = EmberButtonStyle.Text,
                    maxLines = 1,
                )
            }
        }
    }
}
