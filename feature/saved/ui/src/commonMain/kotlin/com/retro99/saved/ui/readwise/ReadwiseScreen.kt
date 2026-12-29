package com.retro99.saved.ui.readwise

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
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
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.saved.domain.readwise.Readwise
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.domain.readwise.ReadwiseResult
import com.retro99.saved.domain.readwise.ReadwiseSend
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.general_cancel
import resources.translations.readwise_books
import resources.translations.readwise_check
import resources.translations.readwise_checking
import resources.translations.readwise_connect_again
import resources.translations.readwise_connected_announce
import resources.translations.readwise_connected_meta
import resources.translations.readwise_connected_status
import resources.translations.readwise_disconnect
import resources.translations.readwise_disconnect_body
import resources.translations.readwise_disconnect_confirm
import resources.translations.readwise_disconnect_title
import resources.translations.readwise_error_offline
import resources.translations.readwise_error_server
import resources.translations.readwise_error_token
import resources.translations.readwise_expired_body
import resources.translations.readwise_expired_meta
import resources.translations.readwise_get_token
import resources.translations.readwise_intro
import resources.translations.readwise_last_sent
import resources.translations.readwise_last_sent_never
import resources.translations.readwise_last_sent_title
import resources.translations.readwise_new_to_send
import resources.translations.readwise_nothing_new
import resources.translations.readwise_send_now
import resources.translations.readwise_sending_count
import resources.translations.readwise_sent_so_far
import resources.translations.readwise_sent_so_far_title
import resources.translations.readwise_status_not_connected
import resources.translations.readwise_status_not_sending
import resources.translations.readwise_step_copy
import resources.translations.readwise_step_open
import resources.translations.readwise_step_paste
import resources.translations.readwise_steps_title
import resources.translations.readwise_token_helper
import resources.translations.readwise_token_helper_web
import resources.translations.readwise_token_hide
import resources.translations.readwise_token_label
import resources.translations.readwise_token_note
import resources.translations.readwise_token_note_web
import resources.translations.readwise_token_show
import resources.translations.saved_readwise_sent
import resources.translations.servers_status_connected_plain
import resources.translations.settings_readwise_subtitle
import resources.translations.settings_readwise_title
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.dayAndTimeText

enum class ReadwiseRowStatus { NotConnected, Connected, NotSending }

/** The Settings row's status, from this device's Readwise state. */
@Composable
fun rememberReadwiseRowStatus(): ReadwiseRowStatus {
    val service: ReadwiseService = koinInject()
    val local by service.local.collectAsState()
    return when {
        local.connected && local.expired -> ReadwiseRowStatus.NotSending
        local.connected -> ReadwiseRowStatus.Connected
        else -> ReadwiseRowStatus.NotConnected
    }
}

/** Settings → Library & sync, last row: "Readwise" with its status in words. */
@Composable
fun ReadwiseSettingsRow(status: ReadwiseRowStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    EmberSettingRow(
        title = stringResource(StringRes.settings_readwise_title),
        subtitle = stringResource(StringRes.settings_readwise_subtitle),
        icon = Icons.AutoMirrored.Filled.OpenInNew,
        onClick = onClick,
        modifier = modifier,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (status) {
                    ReadwiseRowStatus.NotSending -> Text(stringResource(StringRes.readwise_status_not_sending), color = colors.destructive, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    ReadwiseRowStatus.Connected -> Text(stringResource(StringRes.servers_status_connected_plain), color = colors.success, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    ReadwiseRowStatus.NotConnected -> Text(stringResource(StringRes.readwise_status_not_connected), color = colors.ink2, fontSize = 14.sp)
                }
                EmberChevron()
            }
        },
    )
}

/**
 * The Readwise screen: Connect when not connected (or after "Connect again"), else Connected.
 * [onConnected] runs after a token is accepted (the export sheet closes its Connect overlay).
 */
@Composable
fun ReadwiseScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    onConnected: () -> Unit = {},
) {
    val service: ReadwiseService = koinInject()
    val local by service.local.collectAsState()
    val send by service.send.collectAsState()
    val books by remember(service) { service.allBooks }.collectAsState(emptyList())
    var reconnecting by rememberSaveable { mutableStateOf(false) }
    var justConnected by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
        // On the content's 720 column; back glyph over the cards' edge and title at 56, as Settings' other sub-screens.
        if (showTitle) EmberTopBar(
            title = stringResource(StringRes.settings_readwise_title),
            onBack = onBack,
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 720.dp),
            // Dense (web) has a 40 dp back button: 4 more each side keeps the glyph at 20 and the title at 56.
            horizontalPadding = if (Ember.dense) 12.dp else 8.dp,
            titleStartPadding = if (Ember.dense) 4.dp else 0.dp,
        )
        Box(Modifier.weight(1f).fillMaxWidth().verticalScrollOnPage(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!local.connected || reconnecting) {
                    ConnectContent(service) {
                        reconnecting = false
                        justConnected = true
                        onConnected()
                    }
                } else {
                    ConnectedContent(
                        local = local,
                        send = send,
                        pending = ReadwiseService.pending(books, local).size,
                        justConnected = justConnected,
                        service = service,
                        onConnectAgain = { reconnecting = true },
                    )
                }
            }
        }
    }
}

private enum class ConnectError { Token, Offline, Server }

@Composable
private fun ConnectContent(service: ReadwiseService, onConnected: () -> Unit) {
    val colors = Ember.colors
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // Never saved to instance state: the token stays out of saved bundles.
    var token by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<ConnectError?>(null) }
    val web = isWebPlatform()

    Text(
        stringResource(StringRes.readwise_intro),
        style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 24.sp),
        color = colors.ink2,
    )
    EmberCard {
        Text(stringResource(StringRes.readwise_steps_title).uppercase(), style = Ember.type.eyebrow, color = colors.ink2)
        Step(1, stringResource(StringRes.readwise_step_open))
        EmberButton(
            stringResource(StringRes.readwise_get_token),
            onClick = { uriHandler.openUri(Readwise.TOKEN_PAGE) },
            style = EmberButtonStyle.Text,
            icon = Icons.AutoMirrored.Filled.OpenInNew,
            modifier = Modifier.padding(start = 24.dp),
        )
        Step(2, stringResource(StringRes.readwise_step_copy))
        Step(3, stringResource(StringRes.readwise_step_paste))
    }
    val toggleLabel = stringResource(if (visible) StringRes.readwise_token_hide else StringRes.readwise_token_show)
    EmberTextField(
        value = token,
        onValueChange = { value ->
            token = value
            if (error == ConnectError.Token) error = null
        },
        label = stringResource(StringRes.readwise_token_label),
        enabled = !checking,
        isError = error == ConnectError.Token,
        errorText = stringResource(StringRes.readwise_error_token),
        helperText = if (error == ConnectError.Token) null else stringResource(if (web) StringRes.readwise_token_helper_web else StringRes.readwise_token_helper),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        trailing = {
            IconButton(onClick = { visible = !visible }, modifier = Modifier.size(48.dp)) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, toggleLabel, tint = colors.ink2)
            }
        },
    )
    when (error) {
        ConnectError.Offline -> ErrorBox(stringResource(StringRes.readwise_error_offline))
        ConnectError.Server -> ErrorBox(stringResource(StringRes.readwise_error_server))
        else -> Unit
    }
    EmberButton(
        stringResource(if (checking) StringRes.readwise_checking else StringRes.readwise_check),
        onClick = {
            checking = true
            error = null
            scope.launch {
                val result = service.connect(token)
                checking = false
                when (result) {
                    ReadwiseResult.Ok -> {
                        token = ""
                        onConnected()
                    }
                    ReadwiseResult.Unauthorized -> error = ConnectError.Token
                    ReadwiseResult.Offline -> error = ConnectError.Offline
                    else -> error = ConnectError.Server
                }
            }
        },
        enabled = token.isNotBlank() && !checking,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    )
}

@Composable
private fun Step(number: Int, text: String) {
    Row(Modifier.padding(top = 10.dp)) {
        Text("$number", color = Ember.colors.accentText, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.width(24.dp))
        Text(text, color = Ember.colors.ink, fontSize = 15.sp, lineHeight = 22.sp)
    }
}

@Composable
internal fun ErrorBox(message: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().clipFill(Ember.colors.errorContainer, RoundedCornerShape(16.dp))
            .padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(message, color = Ember.colors.ink, fontSize = 14.sp, lineHeight = 20.sp)
        action?.invoke()
    }
}

@Composable
private fun ConnectedContent(
    local: ReadwiseLocal,
    send: ReadwiseSend,
    pending: Int,
    justConnected: Boolean,
    service: ReadwiseService,
    onConnectAgain: () -> Unit,
) {
    val colors = Ember.colors
    var confirmDisconnect by remember { mutableStateOf(false) }
    val web = isWebPlatform()
    var noticeCount by remember { mutableStateOf<Int?>(null) }

    EmberCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile()
            Spacer(Modifier.width(14.dp))
            val announce = stringResource(StringRes.readwise_connected_announce)
            // Design: TalkBack says "Connected to Readwise" once; the visible meta stays the same.
            Column(if (justConnected) Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce } else Modifier) {
                if (local.expired) {
                    Text(stringResource(StringRes.readwise_status_not_sending), color = colors.destructive, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(stringResource(StringRes.readwise_expired_meta), style = Ember.type.meta, color = colors.ink2)
                } else {
                    Text(stringResource(StringRes.readwise_connected_status), color = colors.success, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(stringResource(StringRes.readwise_connected_meta), style = Ember.type.meta, color = colors.ink2)
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.line)
        InfoRow(
            stringResource(StringRes.readwise_last_sent_title),
            local.lastSentAt?.let { at ->
                pluralStringResource(PluralRes.readwise_last_sent, local.lastSentCount, dayAndTimeText(at.toEpochMilliseconds()), local.lastSentCount)
            } ?: stringResource(StringRes.readwise_last_sent_never),
        )
        val sentBooks = local.sent.values.toSet().size
        InfoRow(
            stringResource(StringRes.readwise_sent_so_far_title),
            pluralStringResource(
                PluralRes.readwise_sent_so_far,
                local.sent.size,
                local.sent.size,
                pluralStringResource(PluralRes.readwise_books, sentBooks, sentBooks),
            ),
        )
    }

    if (local.expired) {
        ErrorBox(stringResource(StringRes.readwise_expired_body))
        EmberButton(stringResource(StringRes.readwise_connect_again), onClick = onConnectAgain, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
    } else {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            when (send) {
                is ReadwiseSend.Sending -> {
                    Text(stringResource(StringRes.readwise_sending_count, send.done, send.total), style = Ember.type.meta, color = colors.ink2)
                    EmberProgress(progress = if (send.total == 0) 0f else send.done.toFloat() / send.total, height = 4.dp, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                is ReadwiseSend.Sent -> Text(pluralStringResource(PluralRes.saved_readwise_sent, send.count, send.count), color = colors.success, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                else -> Text(
                    if (pending > 0) pluralStringResource(PluralRes.readwise_new_to_send, pending, pending) else stringResource(StringRes.readwise_nothing_new),
                    style = Ember.type.meta,
                    color = colors.ink2,
                )
            }
        }
        if (send is ReadwiseSend.Failed) SendFailureBox(send, onRetry = { service.send(null) }, onConnectAgain = onConnectAgain)
        EmberButton(
            stringResource(StringRes.readwise_send_now),
            onClick = { if (local.noticeAccepted) service.send(null) else noticeCount = pending },
            enabled = pending > 0 && send !is ReadwiseSend.Sending,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        // shortcut: no "Send new highlights automatically" switch (left out of v1 by the overseer, design §3), add it here when Rok wants it.
    }
    Text(
        stringResource(if (web) StringRes.readwise_token_note_web else StringRes.readwise_token_note),
        color = colors.ink2,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        modifier = Modifier.fillMaxWidth().clipFill(colors.surfaceSelected, RoundedCornerShape(16.dp)).padding(16.dp),
    )
    EmberButton(
        stringResource(StringRes.readwise_disconnect),
        onClick = { confirmDisconnect = true },
        style = EmberButtonStyle.Outline,
        destructive = true,
        modifier = Modifier.heightIn(min = 52.dp).then(if (web) Modifier else Modifier.fillMaxWidth()),
    )
    if (confirmDisconnect) {
        ReadwiseDisconnectDialog({ confirmDisconnect = false }) {
            confirmDisconnect = false
            service.disconnect()
        }
    }
    noticeCount?.let { count ->
        ReadwiseNoticeSheet(
            count = count,
            onSend = {
                noticeCount = null
                service.acceptNotice()
                service.send(null)
            },
            onDismiss = { noticeCount = null },
        )
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        Text(title, style = Ember.type.meta, color = Ember.colors.ink2)
        Text(value, color = Ember.colors.ink, fontSize = 15.sp)
    }
}

/** 36dp soft tile with the generic "send out" glyph; never Readwise's logo. */
@Composable
internal fun IconTile(icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Filled.OpenInNew) {
    Box(
        Modifier.size(36.dp).clipFill(Ember.colors.chip, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Ember.colors.accentText, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun ReadwiseDisconnectDialog(onDismiss: () -> Unit, onDisconnect: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.readwise_disconnect_title),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.readwise_disconnect_confirm), EmberDialogActionStyle.Destructive, onClick = onDisconnect),
        ),
    ) {
        EmberDialogBody(stringResource(StringRes.readwise_disconnect_body))
    }
}
