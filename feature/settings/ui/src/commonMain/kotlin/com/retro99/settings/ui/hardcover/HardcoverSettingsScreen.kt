package com.retro99.settings.ui.hardcover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.verticalScrollOnPage
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.settingStatusSubtitle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.dayAndTimeText
import com.retro99.hardcover.Hardcover
import com.retro99.hardcover.HardcoverLocal
import com.retro99.hardcover.HARDCOVER_SYNC_LABEL
import com.retro99.hardcover.HardcoverProblem
import com.retro99.hardcover.HardcoverResult
import com.retro99.hardcover.HardcoverService
import com.retro99.hardcover.ofIssue
import com.retro99.sync.domain.SyncRepository
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import resources.translations.general_cancel
import resources.translations.hardcover_auto_subtitle
import resources.translations.hardcover_auto_title
import resources.translations.hardcover_check
import resources.translations.hardcover_checking
import resources.translations.hardcover_connect_again
import resources.translations.hardcover_connected_as
import resources.translations.hardcover_connected_title
import resources.translations.hardcover_disconnect
import resources.translations.hardcover_disconnect_body
import resources.translations.hardcover_disconnect_confirm
import resources.translations.hardcover_disconnect_title
import resources.translations.hardcover_error_offline
import resources.translations.hardcover_error_scope
import resources.translations.hardcover_error_server
import resources.translations.hardcover_error_token
import resources.translations.hardcover_intro
import resources.translations.hardcover_link_sub
import resources.translations.hardcover_link_title
import resources.translations.hardcover_last_sent_never
import resources.translations.hardcover_last_sent_title
import resources.translations.hardcover_note
import resources.translations.hardcover_off_note
import resources.translations.hardcover_problem_expired
import resources.translations.hardcover_problem_offline
import resources.translations.hardcover_problem_permission
import resources.translations.hardcover_problem_rate
import resources.translations.hardcover_problem_unavailable
import resources.translations.hardcover_problem_unexpected
import resources.translations.hardcover_status_not_connected
import resources.translations.hardcover_status_not_sending
import resources.translations.hardcover_token_helper
import resources.translations.hardcover_token_hide
import resources.translations.hardcover_token_label
import resources.translations.hardcover_token_show
import resources.translations.servers_status_connected_plain
import resources.translations.sources_not_set_up
import resources.translations.settings_hardcover_title

enum class HardcoverRowStatus { NotConnected, Connected, Off, NotSending }

/** The summary distinguishes a rejected token from an account whose sending is switched off. */
fun hardcoverRowStatusOf(local: HardcoverLocal, problem: HardcoverProblem?): HardcoverRowStatus = when {
    !local.connected -> HardcoverRowStatus.NotConnected
    local.expired || problem == HardcoverProblem.Expired -> HardcoverRowStatus.NotSending
    !local.enabled -> HardcoverRowStatus.Off
    else -> HardcoverRowStatus.Connected
}

/** Why a token could not be connected, or null when it could. */
enum class HardcoverConnectError { Token, Scope, Offline, Server }

fun hardcoverConnectErrorOf(result: HardcoverResult<*>): HardcoverConnectError? = when (result) {
    is HardcoverResult.Ok -> null
    HardcoverResult.Unauthorized -> HardcoverConnectError.Token
    is HardcoverResult.MissingScope -> HardcoverConnectError.Scope
    HardcoverResult.Offline -> HardcoverConnectError.Offline
    else -> HardcoverConnectError.Server
}

/** The trouble to show: the last pass's, else the one kept from an earlier run of the app (a sync issue code, translated by the caller's strings). */
@Composable
fun rememberHardcoverProblem(): HardcoverProblem? {
    val service: HardcoverService = koinInject()
    val sync = getKoin().getOrNull<SyncRepository>()
    val live by service.problem.collectAsState()
    val kept by remember(sync) { sync?.observeDestinationIssues()?.map { it[HARDCOVER_SYNC_LABEL] } ?: flowOf(null) }.collectAsState(null)
    return hardcoverProblemToShow(live, kept)
}

/** The last pass's trouble, else the stored sync issue [kept] (a code; text from an older build shows nothing). */
fun hardcoverProblemToShow(live: HardcoverProblem?, kept: String?): HardcoverProblem? = live ?: HardcoverProblem.ofIssue(kept)

@Composable
fun rememberHardcoverRowStatus(): HardcoverRowStatus {
    val service: HardcoverService = koinInject()
    val local by service.local.collectAsState()
    return hardcoverRowStatusOf(local, rememberHardcoverProblem())
}

/** Sync & sources lists Hardcover with the other integrations. */
@Composable
fun HardcoverSettingsRow(status: HardcoverRowStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    EmberSettingRow(
        title = stringResource(StringRes.settings_hardcover_title),
        subtitle = stringResource(
            when (status) {
                HardcoverRowStatus.Off, HardcoverRowStatus.NotSending -> StringRes.hardcover_status_not_sending
                HardcoverRowStatus.Connected -> StringRes.servers_status_connected_plain
                HardcoverRowStatus.NotConnected -> StringRes.sources_not_set_up
            },
        ),
        icon = Icons.Outlined.StarOutline,
        onClick = onClick,
        modifier = modifier,
        trailing = { EmberChevron() },
    )
}

/** The Hardcover screen: paste a token when not connected (or "Paste a new token"), else the connected view. */
@Composable
fun HardcoverScreen(onBack: () -> Unit, modifier: Modifier = Modifier, showTitle: Boolean = true) {
    val service: HardcoverService = koinInject()
    val local by service.local.collectAsState()
    val problem = rememberHardcoverProblem()
    var reconnecting by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
        if (showTitle) EmberTopBar(
            title = stringResource(StringRes.settings_hardcover_title),
            onBack = onBack,
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 720.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth().verticalScrollOnPage(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!local.connected || reconnecting) {
                    ConnectContent(service) { reconnecting = false }
                } else {
                    ConnectedContent(local, problem, service) { reconnecting = true }
                }
            }
        }
    }
}

@Composable
private fun ConnectContent(service: HardcoverService, onConnected: () -> Unit) {
    val colors = Ember.colors
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // Never saved to instance state: the token stays out of saved bundles.
    var token by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<HardcoverConnectError?>(null) }

    Text(stringResource(StringRes.hardcover_intro), style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 24.sp), color = colors.ink2)
    EmberCard(contentPadding = 0.dp) {
        EmberSettingRow(
            title = stringResource(StringRes.hardcover_link_title),
            subtitle = stringResource(StringRes.hardcover_link_sub),
            icon = Icons.AutoMirrored.Filled.OpenInNew,
            onClick = { uriHandler.openUri(Hardcover.TOKEN_PAGE) },
        )
    }
    val toggleLabel = stringResource(if (visible) StringRes.hardcover_token_hide else StringRes.hardcover_token_show)
    EmberTextField(
        value = token,
        onValueChange = { value ->
            token = value
            if (error == HardcoverConnectError.Token) error = null
        },
        label = stringResource(StringRes.hardcover_token_label),
        enabled = !checking,
        isError = error == HardcoverConnectError.Token,
        errorText = stringResource(StringRes.hardcover_error_token),
        helperText = if (error == HardcoverConnectError.Token) null else stringResource(StringRes.hardcover_token_helper),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        trailing = {
            IconButton(onClick = { visible = !visible }, modifier = Modifier.size(48.dp)) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, toggleLabel, tint = colors.ink2)
            }
        },
    )
    when (error) {
        HardcoverConnectError.Scope -> MessageBox(stringResource(StringRes.hardcover_error_scope))
        HardcoverConnectError.Offline -> MessageBox(stringResource(StringRes.hardcover_error_offline))
        HardcoverConnectError.Server -> MessageBox(stringResource(StringRes.hardcover_error_server))
        else -> Unit
    }
    EmberButton(
        stringResource(if (checking) StringRes.hardcover_checking else StringRes.hardcover_check),
        onClick = {
            checking = true
            error = null
            scope.launch {
                val result = try {
                    service.connect(token)
                } finally {
                    checking = false
                }
                error = hardcoverConnectErrorOf(result)
                if (error == null) {
                    token = ""
                    onConnected()
                }
            }
        },
        enabled = token.isNotBlank() && !checking,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    )
}

@Composable
private fun MessageBox(message: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().clipFill(Ember.colors.errorContainer, RoundedCornerShape(16.dp)).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(message, color = Ember.colors.ink, fontSize = 14.sp, lineHeight = 20.sp)
        action?.invoke()
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        color = Ember.colors.ink2,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        modifier = Modifier.fillMaxWidth().clipFill(Ember.colors.surfaceSelected, RoundedCornerShape(16.dp)).padding(16.dp),
    )
}

@Composable
private fun ConnectedContent(local: HardcoverLocal, problem: HardcoverProblem?, service: HardcoverService, onConnectAgain: () -> Unit) {
    val colors = Ember.colors
    var confirmDisconnect by remember { mutableStateOf(false) }
    val expired = local.expired || problem == HardcoverProblem.Expired

    EmberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clipFill(colors.chip, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, tint = colors.accentText, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                if (expired) {
                    Text(stringResource(StringRes.hardcover_status_not_sending), color = colors.destructive, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                } else {
                    Text(stringResource(StringRes.hardcover_connected_title), color = colors.success, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                local.username?.let { Text(stringResource(StringRes.hardcover_connected_as, it), style = Ember.type.meta, color = colors.ink2) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.line)
        Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
            Text(stringResource(StringRes.hardcover_last_sent_title), style = Ember.type.meta, color = colors.ink2)
            Text(local.lastSentAtMillis?.let { dayAndTimeText(it) } ?: stringResource(StringRes.hardcover_last_sent_never), color = colors.ink, fontSize = 15.sp)
        }
    }
    if (problem != null) {
        MessageBox(stringResource(problemText(problem))) {
            if (expired) EmberButton(stringResource(StringRes.hardcover_connect_again), onClick = onConnectAgain, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
        }
    } else if (local.expired) {
        MessageBox(stringResource(StringRes.hardcover_problem_expired)) {
            EmberButton(stringResource(StringRes.hardcover_connect_again), onClick = onConnectAgain, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
        }
    }
    EmberCard(contentPadding = 0.dp) {
        EmberSwitchRow(
            title = stringResource(StringRes.hardcover_auto_title),
            subtitle = stringResource(StringRes.hardcover_auto_subtitle),
            checked = local.enabled,
            onCheckedChange = { service.setEnabled(it) },
            icon = Icons.AutoMirrored.Filled.MenuBook,
        )
    }
    if (!local.enabled) Note(stringResource(StringRes.hardcover_off_note))
    Note(stringResource(StringRes.hardcover_note))
    EmberButton(
        stringResource(StringRes.hardcover_disconnect),
        onClick = { confirmDisconnect = true },
        style = EmberButtonStyle.Outline,
        destructive = true,
        modifier = Modifier.heightIn(min = 52.dp).fillMaxWidth(),
    )
    if (confirmDisconnect) {
        EmberDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = stringResource(StringRes.hardcover_disconnect_title),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.general_cancel)) { confirmDisconnect = false },
                EmberDialogAction(stringResource(StringRes.hardcover_disconnect_confirm), EmberDialogActionStyle.Destructive) {
                    confirmDisconnect = false
                    service.disconnectSoon()
                },
            ),
        ) {
            EmberDialogBody(stringResource(StringRes.hardcover_disconnect_body))
        }
    }
}

private fun problemText(problem: HardcoverProblem) = when (problem) {
    HardcoverProblem.Expired -> StringRes.hardcover_problem_expired
    HardcoverProblem.MissingPermission -> StringRes.hardcover_problem_permission
    HardcoverProblem.Offline -> StringRes.hardcover_problem_offline
    HardcoverProblem.Unavailable -> StringRes.hardcover_problem_unavailable
    HardcoverProblem.RateLimited -> StringRes.hardcover_problem_rate
    HardcoverProblem.Unexpected -> StringRes.hardcover_problem_unexpected
}
