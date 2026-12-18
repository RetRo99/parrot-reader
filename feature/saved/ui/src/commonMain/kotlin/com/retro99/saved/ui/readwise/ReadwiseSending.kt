package com.retro99.saved.ui.readwise

import com.retro99.base.ui.replay.noSessionReplayInReader
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.readwise.Readwise
import com.retro99.saved.domain.readwise.ReadwiseSend
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.saved.ui.WholeWordRow
import com.retro99.saved.ui.SheetTitleRow
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.general_retry
import resources.translations.readwise_connect_again
import resources.translations.readwise_expired_body
import resources.translations.readwise_notice_body
import resources.translations.readwise_notice_books
import resources.translations.readwise_notice_highlights
import resources.translations.readwise_notice_nothing_else
import resources.translations.readwise_notice_privacy_link
import resources.translations.readwise_notice_send
import resources.translations.readwise_notice_title
import resources.translations.readwise_notice_where
import resources.translations.readwise_nothing_new
import resources.translations.readwise_status_not_connected
import resources.translations.recap_not_now
import resources.translations.saved_readwise_connect
import resources.translations.saved_readwise_new_all
import resources.translations.saved_readwise_new_book
import resources.translations.saved_readwise_none_offline
import resources.translations.saved_readwise_none_server
import resources.translations.saved_readwise_nothing
import resources.translations.saved_readwise_partly
import resources.translations.saved_readwise_partly_offline
import resources.translations.saved_readwise_partly_server
import resources.translations.saved_readwise_progress
import resources.translations.saved_readwise_send
import resources.translations.saved_readwise_send_a11y
import resources.translations.saved_readwise_send_title
import resources.translations.saved_readwise_sending_title
import resources.translations.saved_readwise_sent
import resources.translations.settings_readwise_title

/**
 * "Send to Readwise" for [books] (the export sheet's scope): status in words, then Send, Connect
 * or Retry. [onSend] gets the count when the first-send notice must come first.
 */
@Composable
fun ReadwiseSendRow(
    books: List<SavedItemsExport.BookNotes>,
    allBooks: Boolean,
    onConnect: () -> Unit,
    onNotice: (count: Int) -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(StringRes.saved_readwise_send_title),
) {
    val service: ReadwiseService = koinInject()
    val local by service.local.collectAsState()
    val send by service.send.collectAsState()
    val colors = Ember.colors
    val total = Readwise.highlights(books).size
    val pending = ReadwiseService.pending(books, local).size
    val sendLabel = stringResource(StringRes.saved_readwise_send_a11y)

    var button: (@Composable () -> Unit)? = null
    var failure: ReadwiseSend.Failed? = null
    val sending = send as? ReadwiseSend.Sending
    val metaText: String
    var metaStrong = false
    var metaColor = colors.ink2
    when {
        !local.connected -> {
            metaText = stringResource(StringRes.readwise_status_not_connected)
            button = { EmberButton(stringResource(StringRes.saved_readwise_connect), onClick = onConnect, style = EmberButtonStyle.Soft, compact = true) }
        }
        sending != null -> metaText = pluralStringResource(PluralRes.saved_readwise_progress, sending.total, sending.done, sending.total)
        local.expired || send is ReadwiseSend.Failed -> {
            failure = send as? ReadwiseSend.Failed ?: ReadwiseSend.Failed(0, pending, ReadwiseSend.Reason.Expired)
            metaText = if (failure.sent > 0) {
                stringResource(StringRes.saved_readwise_partly, failure.sent, failure.total)
            } else {
                newHighlightsText(pending, allBooks)
            }
            metaStrong = failure.sent > 0
            metaColor = if (metaStrong) colors.ink else colors.ink2
        }
        pending == 0 -> {
            val sent = send as? ReadwiseSend.Sent
            metaText = when {
                sent != null -> pluralStringResource(PluralRes.saved_readwise_sent, sent.count, sent.count)
                total > 0 -> stringResource(StringRes.saved_readwise_nothing, total)
                else -> stringResource(StringRes.readwise_nothing_new)
            }
            if (sent != null || total > 0) {
                metaStrong = true
                metaColor = colors.success
            }
        }
        else -> {
            metaText = newHighlightsText(pending, allBooks)
            button = {
                EmberButton(
                    stringResource(StringRes.saved_readwise_send),
                    onClick = { if (local.noticeAccepted) service.send(books) else onNotice(pending) },
                    style = EmberButtonStyle.Soft,
                    compact = true,
                    modifier = Modifier.semantics { contentDescription = sendLabel },
                )
            }
        }
    }

    Column(modifier.fillMaxWidth()) {
        WholeWordRow(Modifier.fillMaxWidth().heightIn(min = 64.dp), end = { button?.invoke() }, start = { Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile()
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (sending != null) stringResource(StringRes.saved_readwise_sending_title) else title,
                    color = colors.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                Text(
                    metaText,
                    style = Ember.type.meta.copy(fontSize = 13.sp),
                    color = metaColor,
                    fontWeight = if (metaStrong) FontWeight.Bold else null,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        } })
        if (sending != null) {
            EmberProgress(
                progress = if (sending.total == 0) 0f else sending.done.toFloat() / sending.total,
                height = 4.dp,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
        failure?.let { failed ->
            Spacer(Modifier.padding(top = 8.dp))
            SendFailureBox(failed, onRetry = { service.send(books) }, onConnectAgain = onConnect)
        }
    }
}

@Composable
private fun newHighlightsText(count: Int, allBooks: Boolean): String =
    if (allBooks) pluralStringResource(PluralRes.saved_readwise_new_all, count, count)
    else pluralStringResource(PluralRes.saved_readwise_new_book, count, count)

/** The error box under a send: what didn't go and why, with Retry (or Connect again on a 401). */
@Composable
internal fun SendFailureBox(failed: ReadwiseSend.Failed, onRetry: () -> Unit, onConnectAgain: () -> Unit) {
    val message = when {
        failed.reason == ReadwiseSend.Reason.Expired -> stringResource(StringRes.readwise_expired_body)
        failed.sent > 0 && failed.reason == ReadwiseSend.Reason.Offline -> stringResource(StringRes.saved_readwise_partly_offline, failed.notSent)
        failed.sent > 0 -> stringResource(StringRes.saved_readwise_partly_server, failed.notSent)
        failed.reason == ReadwiseSend.Reason.Offline -> stringResource(StringRes.saved_readwise_none_offline)
        else -> stringResource(StringRes.saved_readwise_none_server)
    }
    ErrorBox(message) {
        if (failed.reason == ReadwiseSend.Reason.Expired) {
            EmberButton(stringResource(StringRes.readwise_connect_again), onClick = onConnectAgain, style = EmberButtonStyle.Soft, compact = true)
        } else {
            EmberButton(stringResource(StringRes.general_retry), onClick = onRetry, style = EmberButtonStyle.Soft, compact = true)
        }
    }
}

/** "Before you send": what leaves the device and where to. Agreeing is remembered on this device. */
@Composable
fun ReadwiseNotice(count: Int, onSend: () -> Unit, onNotNow: () -> Unit) {
    val colors = Ember.colors
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetTitleRow(stringResource(StringRes.readwise_notice_title), onClose = onNotNow)
        Text(stringResource(StringRes.readwise_notice_body), color = colors.ink, fontSize = 15.sp, lineHeight = 22.sp)
        NoticeRow(Icons.Outlined.MenuBook, stringResource(StringRes.readwise_notice_books))
        NoticeRow(Icons.Outlined.EditNote, stringResource(StringRes.readwise_notice_highlights))
        NoticeRow(Icons.Outlined.Place, stringResource(StringRes.readwise_notice_where))
        Text(stringResource(StringRes.readwise_notice_nothing_else), color = colors.ink2, fontSize = 14.sp, lineHeight = 20.sp)
        EmberButton(
            stringResource(StringRes.readwise_notice_privacy_link),
            onClick = { uriHandler.openUri(Readwise.PRIVACY_PAGE) },
            style = EmberButtonStyle.Text,
            icon = Icons.AutoMirrored.Filled.OpenInNew,
        )
        EmberButton(
            pluralStringResource(PluralRes.readwise_notice_send, count, count),
            onClick = onSend,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        )
        EmberButton(stringResource(StringRes.recap_not_now), onClick = onNotNow, style = EmberButtonStyle.Text, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun NoticeRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon)
        Spacer(Modifier.width(14.dp))
        Text(text, color = Ember.colors.ink, fontSize = 15.sp)
    }
}

@Composable
fun ReadwiseNoticeSheet(count: Int, onSend: () -> Unit, onDismiss: () -> Unit) {
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
            ReadwiseNotice(count, onSend, onDismiss)
        }
    }
}

/** The Connect screen over a sheet; it closes once connected, back to where the reader was. */
@Composable
fun ReadwiseConnectDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ReadwiseScreen(onBack = onDismiss, onConnected = onDismiss, modifier = Modifier.fillMaxSize().noSessionReplayInReader())
    }
}

/**
 * Notes & highlights (all books), under the top bar when connected: the same row in a card.
 * Hidden when not connected, and when nothing is new and no result is showing.
 */
@Composable
fun ReadwiseStrip(books: List<SavedItemsExport.BookNotes>, modifier: Modifier = Modifier) {
    val service: ReadwiseService = koinInject()
    val local by service.local.collectAsState()
    val send by service.send.collectAsState()
    var noticeCount by remember { mutableStateOf<Int?>(null) }
    var connecting by remember { mutableStateOf(false) }
    if (!local.connected) return
    if (!local.expired && send == ReadwiseSend.Idle && ReadwiseService.pending(books, local).isEmpty()) return
    EmberCard(modifier, contentPadding = 14.dp) {
        ReadwiseSendRow(
            books = books,
            allBooks = true,
            onConnect = { connecting = true },
            onNotice = { count -> noticeCount = count },
            title = stringResource(StringRes.settings_readwise_title),
        )
    }
    noticeCount?.let { count ->
        ReadwiseNoticeSheet(
            count = count,
            onSend = {
                noticeCount = null
                service.acceptNotice()
                service.send(books)
            },
            onDismiss = { noticeCount = null },
        )
    }
    if (connecting) ReadwiseConnectDialog(onDismiss = { connecting = false })
}
