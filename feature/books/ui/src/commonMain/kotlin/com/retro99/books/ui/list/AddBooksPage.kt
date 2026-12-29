package com.retro99.books.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberFormSheet
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.windowSize
import com.retro99.books.ui.series.LocalWebSite
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

internal enum class HelperRow { AudioFolder, Paste }

/** Under the main action: the audiobook folder only where the platform keeps audiobooks of the user's own, then paste. */
internal fun helperRows(audioFolder: Boolean): List<HelperRow> =
    if (audioFolder) listOf(HelperRow.AudioFolder, HelperRow.Paste) else listOf(HelperRow.Paste)

/** Reading a link fetches a page; where this platform does that, it needs the network. Pasted text never does. */
internal fun linkNeedsInternet(linksWork: Boolean, offline: Boolean): Boolean = linksWork && offline

/** One line the page says about an import: [text] in words, how it is drawn by [kind], and what its buttons do. */
internal data class AddBooksMessage(
    val kind: StatusKind,
    val text: StatusText,
    val onDismiss: () -> Unit,
    val fixLabel: StatusText? = null,
    val onFix: (() -> Unit)? = null,
)

/** A note the host puts on Add books (the catalogue removed just before it opened): [text], and what its Dismiss does. */
data class AddBooksNote(val text: StatusText, val onDismiss: () -> Unit)

/** A batch that lost a file is a problem, one that added books a result, and one that only found books already there a note. */
internal fun importSummaryKind(summary: ImportBatchSummary): StatusKind = when {
    summary.failed.isNotEmpty() -> StatusKind.Problem
    summary.added > 0 -> StatusKind.Done
    else -> StatusKind.Note
}

/** Only "this book is already in your library" is a note; every other refusal is a problem. */
internal fun importRefusalKind(refusal: StringResource): StatusKind =
    if (refusal.key == StringRes.books_import_already_on_shelf.key) StatusKind.Note else StatusKind.Problem

@Composable
internal fun AddBooksPage(
    onBack: () -> Unit,
    onDevice: () -> Unit,
    onAudioFolder: (() -> Unit)?,
    onRead: (String) -> Unit,
    onClipboard: (() -> Unit)?,
    linksWork: Boolean,
    offline: Boolean,
    yourSources: @Composable () -> Unit,
    onGetBooks: () -> Unit,
    onConnectSource: () -> Unit,
    modifier: Modifier = Modifier,
    /** What the last import said, drawn as status lines in words (rule 5: no snackbar), errors as problems. */
    messages: List<AddBooksMessage> = emptyList(),
    /** Changes when a read was taken in for good: the paste field is then cleared. */
    pasteCleared: Int = 0,
) {
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    val web = LocalWebSite.current
    val guide = LocalGuideEvents.current
    LaunchedEffect(Unit) { guide.event("menu:add") }
    val paste = rememberPasteBookAction(onRead, onClipboard, linksWork, offline, pasteCleared)
    Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
        EmberTopBar(title = stringResource(StringRes.books_add_title), onBack = onBack)
        // On the page's column like the rows below them, not at the window's edge (QA-BUG-3213).
        Column(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier) {
            messages.forEach { message -> AddBooksMessageLine(message) }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .then(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier)
                .navigationBarsPadding().padding(bottom = 32.dp),
        ) {
            EmberGroupCard {
                EmberSettingRow(
                    title = stringResource(StringRes.add_books_browse_catalogues),
                    subtitle = stringResource(StringRes.add_books_free_row_sub),
                    icon = Icons.Outlined.Language, onClick = onGetBooks, trailing = { EmberChevron() },
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(if (web) StringRes.web_site_add_from_computer else StringRes.books_add_device),
                    subtitle = null, icon = Icons.Outlined.Add, onClick = onDevice, trailing = { EmberChevron() },
                )
                helperRows(onAudioFolder != null).forEach { row ->
                    EmberRowDivider()
                    when (row) {
                        HelperRow.AudioFolder -> EmberSettingRow(
                            title = stringResource(StringRes.books_add_audio_folder),
                            subtitle = stringResource(StringRes.books_add_audio_folder_sub),
                            icon = Icons.Outlined.Headphones, onClick = onAudioFolder!!, trailing = { EmberChevron() },
                        )
                        HelperRow.Paste -> EmberSettingRow(
                            title = stringResource(if (linksWork) StringRes.add_books_paste_row else StringRes.books_add_paste),
                            subtitle = stringResource(if (linkNeedsInternet(linksWork, offline)) StringRes.sources_offline else StringRes.add_books_paste_row_sub),
                            icon = Icons.Outlined.Link, onClick = paste, trailing = { EmberChevron() },
                        )
                    }
                }
            }
            EmberSectionHeader(stringResource(StringRes.add_books_section_sources))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                yourSources()
                EmberGroupCard {
                    EmberSettingRow(
                        title = stringResource(StringRes.books_dock_connect_server),
                        subtitle = null, icon = Icons.Outlined.Dns, onClick = { guide.event("enter:connect"); onConnectSource() },
                        trailing = { EmberChevron() }, modifier = Modifier.tipAnchor("connect-row"),
                    )
                }
            }
        }
    }

}

/** The paste draft survives dismissal until the reader takes the text in. */
@Composable
internal fun rememberPasteBookAction(
    onRead: (String) -> Unit,
    onClipboard: (() -> Unit)?,
    linksWork: Boolean,
    offline: Boolean,
    pasteCleared: Int,
): () -> Unit {
    var pasting by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var seen by rememberSaveable { mutableStateOf(pasteCleared) }
    LaunchedEffect(pasteCleared) { if (pasteCleared != seen) { seen = pasteCleared; text = "" } }
    if (pasting) {
        PasteSheet(
            text = text, onText = { text = it }, linksWork = linksWork, needsInternet = linkNeedsInternet(linksWork, offline),
            onRead = { pasting = false; onRead(text) },
            onClipboard = onClipboard?.let { { pasting = false; it() } },
            onDismiss = { pasting = false },
        )
    }
    return { pasting = true }
}

/** One thing an import said, as a status line with Dismiss and, where there is one, its fix. */
@Composable
private fun AddBooksMessageLine(message: AddBooksMessage) {
    val spec = StatusLineSpec(
        kind = message.kind,
        icon = Icons.Outlined.Info,
        headline = message.text,
        fix = message.fixLabel?.let { StatusButton(it, true) },
        second = StatusButton(StatusText(StringRes.add_books_dismiss), false),
    )
    StatusLine(
        spec = spec,
        onAction = { fix -> if (fix) message.onFix?.invoke() else message.onDismiss() },
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

/**
 * The small paste sheet: the field, one filled Read and, where the platform has a clipboard it can read, a Read from
 * clipboard text button. The page keeps what was typed until a read is taken in for good, so a refused read can be fixed.
 */
@Composable
private fun PasteSheet(
    text: String,
    onText: (String) -> Unit,
    linksWork: Boolean,
    needsInternet: Boolean,
    onRead: () -> Unit,
    onClipboard: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val windowHeight = windowSize().height
    val shortWindow = !LocalWebSite.current && windowHeight < 480.dp
    // Leave the field visible on entry when a landscape keyboard would take most of the window.
    LaunchedEffect(Unit) { if (!shortWindow) runCatching { focus.requestFocus() } }
    EmberFormSheet(
        title = stringResource(if (linksWork) StringRes.add_books_paste_row else StringRes.books_add_paste),
        onDismiss = onDismiss,
        actionLabel = stringResource(StringRes.read_paste_confirm),
        onAction = onRead,
        cancelLabel = stringResource(StringRes.general_cancel),
        actionEnabled = text.isNotBlank(),
        scrollActions = shortWindow,
    ) {
        EmberTextField(
            value = text,
            onValueChange = onText,
            label = stringResource(if (linksWork) StringRes.read_paste_label else StringRes.read_paste_label_text),
            helperText = stringResource(StringRes.read_paste_helper),
            focusRequester = focus,
            singleLine = false,
            minLines = if (shortWindow) 2 else 4,
            maxLines = 10,
        )
        if (!linksWork) {
            val note = if (LocalWebSite.current) StringRes.read_paste_web_note else StringRes.read_paste_device_note
            Text(text = stringResource(note), style = Ember.type.meta, color = Ember.colors.ink2)
        }
        if (needsInternet) Text(text = stringResource(StringRes.sources_offline), style = Ember.type.meta, color = Ember.colors.ink2)
        if (onClipboard != null) {
            EmberButton(stringResource(StringRes.books_add_clipboard), onClipboard, Modifier.fillMaxWidth(), style = EmberButtonStyle.Soft)
        }
    }
}

/**
 * Whether the device has no network, checked every few seconds while the page shows. False when the platform cannot tell
 * or the app gives no [com.retro99.server.api.DeviceOnline]: it never claims "offline" without knowing.
 */
@Composable
internal fun rememberDeviceOffline(): Boolean {
    val koin = org.koin.compose.getKoin()
    val online = remember(koin) { runCatching { koin.getOrNull<com.retro99.server.api.DeviceOnline>() }.getOrNull() }
    var offline by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(online) {
        if (online == null) return@LaunchedEffect
        while (true) {
            offline = !online.isOnline()
            kotlinx.coroutines.delay(4_000)
        }
    }
    return offline
}
