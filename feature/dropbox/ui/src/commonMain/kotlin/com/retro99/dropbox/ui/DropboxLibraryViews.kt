package com.retro99.dropbox.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.CentredPage
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.*

@Composable
private fun booksCount(count: Int) = pluralStringResource(Res.plurals.dropbox_books_count, count, count)

/** "Books" as Dropbox shows it; blank means the whole Dropbox. */
@Composable
private fun folderLabel(status: DropboxStatus): String? = when {
    status.folderPath == null -> null
    status.folderName.isNullOrBlank() -> stringResource(StringRes.dropbox_whole_dropbox)
    else -> status.folderName!!
}

/** The second line of the card and the detail: "128 books · checked 5 min ago", or what is wrong. */
@Composable
fun dropboxDetailLine(status: DropboxStatus): String {
    val folder = folderLabel(status)
    return when {
        status.phase == DropboxPhase.Reconnect -> stringResource(StringRes.dropbox_detail_reconnect)
        status.phase == DropboxPhase.FolderGone -> stringResource(StringRes.dropbox_detail_gone, folder.orEmpty())
        folder == null -> stringResource(StringRes.dropbox_detail_no_folder)
        status.lastSyncMs == 0L -> stringResource(StringRes.dropbox_detail_never, booksCount(status.bookCount))
        else -> stringResource(StringRes.dropbox_detail_count, booksCount(status.bookCount), relativeTimeText(status.lastSyncMs))
    }
}

@Composable
fun dropboxStatusText(status: DropboxStatus): String = stringResource(
    when (status.phase) {
        DropboxPhase.Reconnect -> StringRes.dropbox_status_reconnect
        DropboxPhase.FolderGone -> StringRes.dropbox_status_gone
        DropboxPhase.TeamLimit -> StringRes.dropbox_status_team
        DropboxPhase.Paused -> StringRes.dropbox_status_offline
        else -> StringRes.dropbox_status_connected
    },
)

/** The two switches of the "Prepared audio" section and what they do. */
class DropboxAudioControls(
    val sharingOn: Boolean,
    val mobileDataOn: Boolean,
    val onSharing: (Boolean) -> Unit,
    val onMobileData: (Boolean) -> Unit,
)

/** Settings, Libraries: the detail of one Dropbox server. */
@Composable
fun DropboxServerDetail(
    serverId: String,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onChooseFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel = koinViewModel<DropboxServerViewModel> { parametersOf(serverId) }
    val state by viewModel.state.collectAsState()
    LaunchedEffect(state.removed) { if (state.removed) onBack() }
    state.status?.let {
        DropboxServerDetailContent(
            it, onBack, onReconnect, onChooseFolder, viewModel::refresh, viewModel::disconnect, modifier,
            // iPhone and web have no sender, so the switches would promise something that never happens.
            audio = DropboxAudioControls(state.sharingOn, state.mobileDataOn, viewModel::setSharing, viewModel::setMobileData)
                .takeIf { viewModel.senderAvailable },
        )
    }
}

@Composable
fun DropboxServerDetailContent(
    status: DropboxStatus,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onChooseFolder: () -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
    audio: DropboxAudioControls? = null,
) {
    val colors = Ember.colors
    var confirm by remember { mutableStateOf(false) }
    val phase = status.phase
    val noFolder = status.folderPath == null
    val refreshing = phase is DropboxPhase.Scanning
    val folder = folderLabel(status)
    CentredPage {
        Column(modifier.fillMaxSize().clipFill(colors.bg, RoundedCornerShape(0.dp))) {
            // The same header position as the server pages: the back arrow 8dp from the edge.
            EmberTopBar(title = stringResource(StringRes.dropbox_name), onBack = onBack, horizontalPadding = 8.dp)
            // The scroll area spans the page; its column centres under the title (CentredPage, centredMaxWidth).
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Column(Modifier.centredMaxWidth(contentMaxWidth).padding(bottom = 24.dp)) {
                    // An icon tile card with the status in words, like the server page.
                    EmberCard(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            DropboxLogoTile()
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(dropboxStatusText(status), style = Ember.type.cardTitle.copy(fontSize = 18.sp), color = colors.ink)
                                Text(dropboxDetailLine(status), style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2)
                            }
                        }
                    }
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (phase) {
                            DropboxPhase.Paused -> EmberMessageBox(
                                title = stringResource(StringRes.dropbox_offline_box_title), message = stringResource(StringRes.dropbox_offline_box_body),
                            )
                            DropboxPhase.TeamLimit -> EmberMessageBox(
                                title = stringResource(StringRes.dropbox_team_box_title), message = stringResource(StringRes.dropbox_team_box_body), isError = true,
                            )
                            else -> Unit
                        }
                        if (phase == DropboxPhase.Reconnect) EmberButton(stringResource(StringRes.dropbox_reconnect), onReconnect, Modifier.fillMaxWidth())
                        if (phase == DropboxPhase.FolderGone || noFolder) EmberButton(stringResource(StringRes.dropbox_choose_folder), onChooseFolder, Modifier.fillMaxWidth())
                    }
                    EmberSectionHeader(stringResource(StringRes.dropbox_group_library))
                    EmberGroupCard {
                        if (folder != null) {
                            EmberSettingRow(stringResource(StringRes.dropbox_row_folder), folder)
                            EmberRowDivider()
                        }
                        EmberSettingRow(stringResource(StringRes.dropbox_row_change_folder), null, onClick = if (phase == DropboxPhase.Reconnect) null else onChooseFolder, enabled = phase != DropboxPhase.Reconnect)
                        EmberRowDivider()
                        val refreshBlocked = phase == DropboxPhase.Reconnect || phase == DropboxPhase.FolderGone || noFolder
                        EmberSettingRow(
                            title = stringResource(if (refreshing) StringRes.dropbox_row_refreshing else StringRes.dropbox_refresh),
                            subtitle = stringResource(
                                when {
                                    phase == DropboxPhase.Reconnect -> StringRes.dropbox_row_refresh_after_reconnect
                                    refreshBlocked -> StringRes.dropbox_row_refresh_after_folder
                                    refreshing -> StringRes.dropbox_row_refreshing_sub
                                    else -> StringRes.dropbox_row_refresh_sub
                                },
                            ),
                            onClick = onRefresh,
                            enabled = !refreshBlocked && !refreshing,
                        )
                    }
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(StringRes.dropbox_note_title), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink)
                        Text(stringResource(StringRes.dropbox_note_body), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
                    }
                    if (audio != null && dropboxAudioSectionShown(senderAvailable = true, phase = phase)) {
                        val rows = dropboxAudioSettingsUi(sharingOn = audio.sharingOn, needsWrite = status.needsWrite)
                        EmberSectionHeader(stringResource(StringRes.dropbox_audio_section))
                        EmberGroupCard {
                            EmberSwitchRow(
                                stringResource(StringRes.dropbox_audio_switch), stringResource(StringRes.dropbox_audio_switch_sub),
                                audio.sharingOn, audio.onSharing,
                            )
                            if (rows.showMobileSwitch) {
                                EmberRowDivider()
                                EmberSwitchRow(stringResource(StringRes.dropbox_audio_mobile), null, audio.mobileDataOn, audio.onMobileData)
                            }
                            if (rows.showAllowRow) {
                                EmberRowDivider()
                                EmberSettingRow(stringResource(StringRes.dropbox_audio_allow_title), stringResource(StringRes.dropbox_audio_allow_sub), onClick = onReconnect)
                            }
                        }
                    }
                    EmberSectionHeader(stringResource(StringRes.dropbox_group_remove))
                    EmberGroupCard {
                        EmberSettingRow(
                            stringResource(StringRes.dropbox_row_disconnect),
                            stringResource(if (noFolder) StringRes.dropbox_row_disconnect_no_folder_sub else StringRes.dropbox_row_disconnect_sub),
                            isDestructive = true,
                            onClick = { confirm = true },
                        )
                    }
                }
            }
        }
    }
    if (confirm) {
        EmberDialog(
            onDismissRequest = { confirm = false },
            title = stringResource(StringRes.dropbox_disconnect_title),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.dropbox_cancel), onClick = { confirm = false }),
                EmberDialogAction(stringResource(StringRes.dropbox_disconnect_confirm), EmberDialogActionStyle.Destructive, onClick = { confirm = false; onDisconnect() }),
            ),
            body = AnnotatedString(stringResource(StringRes.dropbox_disconnect_body)),
        ) { EmberDialogBody(stringResource(StringRes.dropbox_disconnect_untouched)) }
    }
}

/** The card for a Dropbox server in the list of libraries. */
@Composable
fun DropboxServerCardLines(status: DropboxStatus, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(dropboxCardSub(status.canWrite, status.writeKnown)), style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2)
        Text(dropboxStatusText(status), style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink)
        Text(dropboxDetailLine(status), style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2)
    }
}

/** Board B: the empty shelf's way in. Shown only when [DropboxShelfState.canConnect]. */
@Composable
fun DropboxEmptyShelfCard(onConnect: () -> Unit, modifier: Modifier = Modifier) {
    EmberCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DropboxLogoTile()
            Text(stringResource(StringRes.dropbox_empty_title), style = Ember.type.cardTitle.copy(fontSize = 18.sp), color = Ember.colors.ink)
        }
        Text(stringResource(StringRes.dropbox_empty_body), style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.ink2, modifier = Modifier.padding(vertical = 10.dp))
        EmberButton(stringResource(StringRes.dropbox_connect_row), onConnect, Modifier.fillMaxWidth())
        Text(stringResource(StringRes.dropbox_ask_fine_print), style = Ember.type.meta.copy(fontSize = 12.sp), color = Ember.colors.ink2, modifier = Modifier.padding(top = 8.dp))
    }
}

/** One card above the shelf for the state of a Dropbox server's scan, if it has anything to say. */
@Composable
fun DropboxShelfCards(
    state: DropboxShelfState,
    onReconnect: (serverId: String) -> Unit,
    onChooseFolder: (serverId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.available) return
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        state.servers.forEach { server -> DropboxShelfCard(server.status, { onReconnect(server.serverId) }, { onChooseFolder(server.serverId) }) }
    }
}

@Composable
fun DropboxFirstBookStatus(
    state: DropboxShelfState,
    onReconnect: (serverId: String) -> Unit,
    onChooseFolder: (serverId: String) -> Unit,
) {
    if (!state.available) return
    val server = dropboxStripServer(state.servers) ?: return
    DropboxShelfCard(
        server.status,
        { onReconnect(server.serverId) },
        { onChooseFolder(server.serverId) },
        modifier = Modifier.padding(horizontal = 20.dp),
        firstBook = true,
    )
}

@Composable
fun DropboxShelfCard(
    status: DropboxStatus,
    onReconnect: () -> Unit,
    onChooseFolder: () -> Unit,
    modifier: Modifier = Modifier,
    firstBook: Boolean = false,
) {
    val none = status.phase == DropboxPhase.Idle && status.folderPath != null && status.lastSyncMs > 0 && status.bookCount == 0
    val title: String
    val body: String
    var action: Pair<String, () -> Unit>? = null
    when (val phase = status.phase) {
        is DropboxPhase.Scanning -> { title = stringResource(StringRes.dropbox_scan_title); body = stringResource(StringRes.dropbox_scan_body, phase.found) }
        DropboxPhase.Paused -> { title = stringResource(StringRes.dropbox_paused_title); body = stringResource(StringRes.dropbox_paused_body, status.bookCount) }
        DropboxPhase.Reconnect -> {
            title = stringResource(if (firstBook) StringRes.dropbox_first_signed_out else StringRes.dropbox_reconnect_title)
            body = if (firstBook) {
                stringResource(StringRes.dropbox_first_signed_out_detail, folderLabel(status) ?: stringResource(StringRes.dropbox_whole_dropbox))
            } else stringResource(StringRes.dropbox_reconnect_body)
            action = stringResource(if (firstBook) StringRes.dropbox_first_sign_in else StringRes.dropbox_reconnect) to onReconnect
        }
        DropboxPhase.FolderGone -> {
            title = stringResource(StringRes.dropbox_gone_title)
            body = stringResource(StringRes.dropbox_gone_body, status.folderName.orEmpty())
            action = stringResource(if (firstBook) StringRes.dropbox_choose_another else StringRes.dropbox_choose_folder) to onChooseFolder
        }
        DropboxPhase.Slow -> { title = stringResource(StringRes.dropbox_slow_title); body = stringResource(StringRes.dropbox_slow_body) }
        else -> if (status.folderPath == null) {
            title = stringResource(StringRes.dropbox_shelf_connected); body = stringResource(StringRes.dropbox_shelf_no_folder)
            action = stringResource(StringRes.dropbox_choose_folder) to onChooseFolder
        } else {
            if (!none) return
            title = stringResource(StringRes.dropbox_none_title); body = stringResource(StringRes.dropbox_none_body)
            action = stringResource(StringRes.dropbox_choose_another) to onChooseFolder
        }
    }
    val statusModifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    if (firstBook) {
        EmberMessageBox(body, statusModifier, title = title, isError = status.phase == DropboxPhase.FolderGone) {
            if (status.phase is DropboxPhase.Scanning && Ember.style.animations) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    color = Ember.colors.accent,
                    trackColor = Ember.colors.track,
                )
            }
            action?.let { (label, click) ->
                EmberButton(label, click, Modifier.padding(top = 8.dp), style = EmberButtonStyle.Soft, compact = true)
            }
        }
        return
    }
    EmberCard(statusModifier) {
        Text(title, style = Ember.type.cardTitle.copy(fontSize = 16.sp), color = Ember.colors.ink)
        Text(body, style = Ember.type.meta.copy(fontSize = 14.sp), color = Ember.colors.ink2, modifier = Modifier.padding(top = 4.dp))
        action?.let { (label, click) -> EmberButton(label, click, Modifier.padding(top = 10.dp).fillMaxWidth(), style = EmberButtonStyle.Soft, compact = true) }
    }
}

/** Compact's strip says one thing: the server with the most to say, worst first. */
internal fun dropboxStripServer(servers: List<DropboxShelfServer>): DropboxShelfServer? =
    servers.filter { stripRank(it.status) != null }.minByOrNull { stripRank(it.status)!! }

private fun stripRank(status: DropboxStatus): Int? = when {
    status.phase == DropboxPhase.Reconnect -> 0
    status.phase == DropboxPhase.FolderGone -> 1
    status.folderPath == null -> 2
    status.phase == DropboxPhase.Slow -> 3
    status.phase == DropboxPhase.Paused -> 4
    status.phase is DropboxPhase.Scanning -> 5
    status.phase == DropboxPhase.Idle && status.lastSyncMs > 0 && status.bookCount == 0 -> 6
    else -> null
}

/** Only these two are faults, in `error` colours; a folder not chosen yet is plain. */
internal fun dropboxStripIsFault(status: DropboxStatus): Boolean =
    status.phase == DropboxPhase.Reconnect || status.phase == DropboxPhase.FolderGone

/** Compact notice in place of [DropboxShelfCards]; it leaves when the state does, so it has no dismiss. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DropboxShelfStrip(
    state: DropboxShelfState,
    onReconnect: (serverId: String) -> Unit,
    onChooseFolder: (serverId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.available) return
    val server = dropboxStripServer(state.servers) ?: return
    val status = server.status
    val colors = Ember.colors
    val choose = { onChooseFolder(server.serverId) }
    val fault = dropboxStripIsFault(status)
    val shape = RoundedCornerShape(14.dp)
    val eink = Ember.style.isEink
    val outline = when {
        eink -> Modifier.border(2.dp, colors.ink, shape)
        fault -> Modifier
        else -> Modifier.border(1.dp, colors.line, shape)
    }
    val strip = modifier
        .padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .then(outline)
        .clipFill(if (fault && !eink) colors.errorContainer else colors.surface, shape)
        .semantics { liveRegion = LiveRegionMode.Polite }
        .padding(start = 14.dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
    val action: Pair<String, () -> Unit>?
    val text: String
    when {
        status.phase == DropboxPhase.Reconnect -> {
            text = stringResource(StringRes.dropbox_reconnect_title)
            action = stringResource(StringRes.dropbox_reconnect) to { onReconnect(server.serverId) }
        }
        status.phase == DropboxPhase.FolderGone -> {
            text = stringResource(StringRes.dropbox_gone_title)
            action = stringResource(StringRes.dropbox_choose_folder) to choose
        }
        status.folderPath == null -> {
            text = stringResource(StringRes.dropbox_shelf_no_folder)
            action = stringResource(StringRes.dropbox_strip_choose) to choose
        }
        status.phase == DropboxPhase.Slow -> { text = stringResource(StringRes.dropbox_slow_title); action = null }
        status.phase == DropboxPhase.Paused -> { text = stringResource(StringRes.dropbox_paused_title); action = null }
        status.phase is DropboxPhase.Scanning -> { text = stringResource(StringRes.dropbox_scan_title); action = null }
        else -> {
            FlowRow(
                modifier = strip.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(StringRes.dropbox_none_title), style = Ember.type.label, color = colors.ink)
                EmberButton(stringResource(StringRes.dropbox_choose_another), choose, style = EmberButtonStyle.Text)
            }
            return
        }
    }
    Row(
        modifier = strip,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            style = Ember.type.label,
            color = if (fault && !eink) colors.error else colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        action?.let { (label, click) -> EmberButton(label, click, style = EmberButtonStyle.Text, maxLines = 1, contentColor = if (fault && !eink) colors.error else null) }
    }
}

/** The state the shelf, the Add menu and the empty card read; null-safe where Koin is not running (previews). */
@Composable
fun rememberDropboxShelf(): DropboxShelfState = koinViewModel<DropboxShelfViewModel>().state.collectAsState().value

/** The status block of a Dropbox server's card in Settings, Libraries. */
@Composable
fun DropboxServerCardBody(serverId: String, modifier: Modifier = Modifier) {
    val viewModel = koinViewModel<DropboxServerViewModel> { parametersOf(serverId) }
    val state by viewModel.state.collectAsState()
    state.status?.let { DropboxServerCardLines(it, modifier) }
}
