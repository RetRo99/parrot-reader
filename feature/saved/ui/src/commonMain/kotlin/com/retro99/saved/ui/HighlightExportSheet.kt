package com.retro99.saved.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.saved.domain.HighlightExportFormat
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.SavedCounts
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.saved.ui.readwise.ReadwiseConnectDialog
import com.retro99.saved.ui.readwise.ReadwiseNotice
import com.retro99.saved.ui.readwise.ReadwiseSendRow
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import com.retro99.saved.domain.anki.AnkiDeckMaker
import resources.translations.reader_contents_collapsed
import resources.translations.reader_contents_expanded
import resources.translations.saved_export_all_books
import resources.translations.saved_export_anki_deck_android_only
import resources.translations.saved_export_anki_deck_subtitle
import resources.translations.saved_export_anki_deck_title
import resources.translations.saved_export_anki_subtitle
import resources.translations.saved_export_anki_title
import resources.translations.saved_export_csv_subtitle
import resources.translations.saved_export_csv_title
import resources.translations.saved_export_file_all
import resources.translations.saved_export_file_book
import resources.translations.saved_export_file_size
import resources.translations.saved_export_format
import resources.translations.saved_export_in_books
import resources.translations.saved_export_markdown_subtitle
import resources.translations.saved_export_markdown_title
import resources.translations.saved_export_save
import resources.translations.saved_export_scope
import resources.translations.saved_export_share
import resources.translations.saved_export_sheet_title
import resources.translations.saved_export_text_subtitle
import resources.translations.saved_export_text_title
import resources.translations.saved_export_this_book
import com.retro99.base.ui.compose.clipFill
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.stateDescription
import resources.translations.saved_export_title_this_book
import resources.translations.saved_export_counts_in_order
import resources.translations.saved_export_share_text
import resources.translations.saved_export_share_text_help
import resources.translations.saved_export_copy
import resources.translations.saved_export_copy_help
import resources.translations.saved_export_save_markdown
import resources.translations.saved_export_save_markdown_help
import resources.translations.saved_export_more
import resources.translations.saved_export_more_help
import resources.translations.saved_export_footer

/** One export, ready to save or share. */
data class HighlightExportFile(
    val format: HighlightExportFormat,
    val fileName: String,
    val text: String,
    /** The share sheet's title: the book's, or the all-books file's. */
    val title: String,
)

/** The format the export sheet last used on this device; Markdown at first. */
fun Preferences.lastExportFormat(): HighlightExportFormat =
    HighlightExportFormat.entries.firstOrNull { format -> format.name == getStringOrNull(PreferencesKey.HighlightExportFormat) }
        ?: HighlightExportFormat.Markdown

fun Preferences.rememberExportFormat(format: HighlightExportFormat) =
    putString(PreferencesKey.HighlightExportFormat, format.name)

/** Save: the system save dialog (a download on web). Share: the share sheet; plain text goes as text. */
fun FileSharer.exportHighlights(file: HighlightExportFile, save: Boolean) = when {
    save -> saveTextAsFile(file.fileName, file.text, file.format.mimeType, file.title)
    file.format == HighlightExportFormat.PlainText -> shareText(file.text, file.title)
    else -> shareTextAsFile(file.fileName, file.text, file.format.mimeType, file.title)
}

/** A name every file system takes: no slashes, colons or other reserved characters. */
internal fun exportFileName(base: String, format: HighlightExportFormat): String =
    safeFileBase(base, fallback = "highlights") + "." + format.extension

internal fun safeFileBase(base: String, fallback: String): String =
    base.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").replace(Regex("\\s+"), " ").trim().ifEmpty { fallback }

/** Rounded up, so a small export never reads "about 0 KB". */
internal fun exportSizeKb(text: String): Int = (text.encodeToByteArray().size + 1023) / 1024

/**
 * "Export highlights": scope (this book or all books, when [allBooks] is given and a book is
 * open), format radios (remembered on this device), the file's name and size, then Save to file
 * and Share. [thisBook] is null when opened without a book: the sheet then exports [allBooks].
 */
@Composable
fun HighlightExportSheet(
    thisBook: SavedItemsExport.BookNotes?,
    allBooks: List<SavedItemsExport.BookNotes>?,
    onExport: (file: HighlightExportFile, save: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    val preferences: Preferences = koinInject()
    // Bound only where voices can be written to files (Android); elsewhere the deck row is not offered.
    val koin = getKoin()
    val deckMaker = remember { koin.getOrNull<AnkiDeckMaker>() }
    var format by remember {
        // The deck with audio is never the one the sheet opens on (QA-BUG-2339).
        mutableStateOf(preferences.lastExportFormat().takeUnless { it == HighlightExportFormat.AnkiDeck } ?: HighlightExportFormat.Markdown)
    }
    var moreFormats by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    var everyBook by rememberSaveable { mutableStateOf(thisBook == null) }
    val books = if (everyBook || thisBook == null) allBooks.orEmpty() else listOf(thisBook)
    val labels = savedExportLabels()
    val allBooksLabel = stringResource(StringRes.saved_export_all_books)
    val counts = SavedCounts.of(books.flatMap { book -> book.items })
    val meta = if (everyBook || thisBook == null) {
        "$allBooksLabel · ${savedCountsText(counts)} ${pluralStringResource(PluralRes.saved_export_in_books, books.size, books.size)}"
    } else {
        "${thisBook.title} · ${savedCountsText(counts)}"
    }
    val title = if (everyBook || thisBook == null) {
        stringResource(StringRes.saved_export_file_all, Clock.System.todayIn(TimeZone.currentSystemDefault()).toString())
    } else {
        stringResource(StringRes.saved_export_file_book, thisBook.title)
    }
    val fileName = exportFileName(title, format)
    val text = remember(format, books, labels) { SavedItemsExport.render(format, books, labels) }
    val deck = format == HighlightExportFormat.AnkiDeck && deckMaker != null
    val file = HighlightExportFile(format, fileName, text, if (everyBook || thisBook == null) allBooksLabel else thisBook.title)
    // The three action cards: text to share or copy, and a Markdown file, whatever format More formats has picked.
    val shareTitle = if (everyBook || thisBook == null) allBooksLabel else thisBook.title
    val plainText = remember(books, labels) { SavedItemsExport.render(HighlightExportFormat.PlainText, books, labels) }
    val markdownText = remember(books, labels) { SavedItemsExport.render(HighlightExportFormat.Markdown, books, labels) }
    val plainFile = HighlightExportFile(HighlightExportFormat.PlainText, exportFileName(title, HighlightExportFormat.PlainText), plainText, shareTitle)
    val markdownFile = HighlightExportFile(HighlightExportFormat.Markdown, exportFileName(title, HighlightExportFormat.Markdown), markdownText, shareTitle)

    val readwise: ReadwiseService = koinInject()
    var noticeCount by remember { mutableStateOf<Int?>(null) }
    var connecting by remember { mutableStateOf(false) }
    if (connecting) ReadwiseConnectDialog(onDismiss = { connecting = false })

    EmberBottomSheet(onDismiss = onDismiss) {
        val notice = noticeCount
        if (notice != null) {
            // First send: the sheet's content gives way to what leaves the device; Not now comes back.
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
                ReadwiseNotice(
                    count = notice,
                    onSend = {
                        noticeCount = null
                        readwise.acceptNotice()
                        readwise.send(books)
                    },
                    onNotNow = { noticeCount = null },
                )
            }
            return@EmberBottomSheet
        }
        // Scrolls: in German at 1.3x text on a 320 dp screen the deck states are taller than the window.
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
            val bookScope = thisBook != null && !everyBook
            SheetTitleRow(stringResource(if (bookScope) StringRes.saved_export_title_this_book else StringRes.saved_export_sheet_title), onClose = onDismiss)
            Text(
                if (bookScope) stringResource(StringRes.saved_export_counts_in_order, savedCountsText(counts)) else meta,
                style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 21.sp),
                color = colors.ink2,
            )
            if (thisBook != null && allBooks != null) {
                val scopeLabel = stringResource(StringRes.saved_export_scope)
                val thisBookLabel = stringResource(StringRes.saved_export_this_book)
                EmberSegmented(
                    options = listOf(false, true),
                    selected = everyBook,
                    label = { all -> if (all) allBooksLabel else thisBookLabel },
                    onSelect = { all -> everyBook = all },
                    modifier = Modifier.padding(top = 16.dp).semantics { contentDescription = scopeLabel },
                )
            }
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExportActionCard(stringResource(StringRes.saved_export_share_text), stringResource(StringRes.saved_export_share_text_help)) { onExport(plainFile, false) }
                ExportActionCard(stringResource(StringRes.saved_export_copy), stringResource(StringRes.saved_export_copy_help)) { clipboard.setText(AnnotatedString(plainText)) }
                ExportActionCard(stringResource(StringRes.saved_export_save_markdown), stringResource(StringRes.saved_export_save_markdown_help)) { onExport(markdownFile, true) }
            }
            ExportMoreRow(expanded = moreFormats, onClick = { moreFormats = !moreFormats })
            if (!moreFormats) {
                Text(stringResource(StringRes.saved_export_footer), style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 21.sp), color = colors.ink2, modifier = Modifier.padding(top = 4.dp))
            }
            if (moreFormats) {
            EmberSectionLabel(stringResource(StringRes.saved_export_format), Modifier.padding(top = 20.dp, bottom = 8.dp))
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HighlightExportFormat.entries.filter { it != HighlightExportFormat.AnkiDeck || deckMaker != null }.forEach { option ->
                    val (name, subtitle) = when (option) {
                        HighlightExportFormat.Markdown -> StringRes.saved_export_markdown_title to StringRes.saved_export_markdown_subtitle
                        HighlightExportFormat.PlainText -> StringRes.saved_export_text_title to StringRes.saved_export_text_subtitle
                        HighlightExportFormat.ReadwiseCsv -> StringRes.saved_export_csv_title to StringRes.saved_export_csv_subtitle
                        HighlightExportFormat.AnkiTsv -> StringRes.saved_export_anki_title to StringRes.saved_export_anki_subtitle
                        HighlightExportFormat.AnkiDeck -> StringRes.saved_export_anki_deck_title to StringRes.saved_export_anki_deck_subtitle
                    }
                    FormatRadioRow(stringResource(name), stringResource(subtitle), selected = option == format) {
                        format = option
                        preferences.rememberExportFormat(option)
                    }
                }
            }
            if (deck && deckMaker != null) {
                key(everyBook) {
                    AnkiDeckPanel(
                        maker = deckMaker,
                        books = books,
                        fileName = fileName,
                        shareTitle = file.title,
                        onWordsOnly = {
                            format = HighlightExportFormat.AnkiTsv
                            preferences.rememberExportFormat(HighlightExportFormat.AnkiTsv)
                        },
                    )
                }
            } else {
                if (format == HighlightExportFormat.AnkiTsv && deckMaker == null) {
                    Text(
                        stringResource(StringRes.saved_export_anki_deck_android_only),
                        style = Ember.type.meta.copy(fontSize = 13.sp),
                        color = colors.ink2,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Text(
                    "$fileName · ${stringResource(StringRes.saved_export_file_size, exportSizeKb(text))}",
                    style = Ember.type.meta.copy(fontSize = 13.sp),
                    color = colors.ink2,
                    modifier = Modifier.padding(top = 14.dp),
                )
                EqualButtonsRow(Modifier.fillMaxWidth().padding(top = 16.dp), first = { mod ->
                    EmberButton(
                        stringResource(StringRes.saved_export_save),
                        onClick = { onExport(file, true) },
                        style = EmberButtonStyle.Soft,
                        modifier = mod,
                    )
                }, second = { mod ->
                    EmberButton(
                        stringResource(StringRes.saved_export_share),
                        onClick = { onExport(file, false) },
                        modifier = mod,
                    )
                })
            }
            HorizontalDivider(Modifier.padding(top = 20.dp, bottom = 4.dp), color = colors.line)
            ReadwiseSendRow(
                books = books,
                allBooks = everyBook || thisBook == null,
                onConnect = { connecting = true },
                onNotice = { count -> noticeCount = count },
            )
            }
        }
    }
}

/** A tinted card with a title, one line under it and a chevron: one export action (the marks-export board). */
@Composable
private fun ExportActionCard(title: String, subtitle: String, onClick: () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .clipFill(if (Ember.style.isEink) Color.Transparent else colors.chip, shape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(subtitle, style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.ink2)
    }
}

/** "More formats": CSV, Anki cards and Readwise, 60dp, opens and closes the older format list. */
@Composable
private fun ExportMoreRow(expanded: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    val expandedText = stringResource(StringRes.reader_contents_expanded)
    val collapsedText = stringResource(StringRes.reader_contents_collapsed)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClickLabel = null, onClick = onClick)
            .semantics { this.stateDescription = if (expanded) expandedText else collapsedText },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.saved_export_more), color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(stringResource(StringRes.saved_export_more_help), style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2)
        }
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = colors.ink2)
    }
}

/** 64dp radio row: selected = surfaceSelected fill and an accent outline, a 22dp radio on the left. */
@Composable
private fun FormatRadioRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    val eink = Ember.style.isEink
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(shape)
            .then(if (selected) Modifier.background(colors.surfaceSelected) else Modifier)
            .border(
                when {
                    eink -> 2.dp
                    selected -> 1.5.dp
                    else -> 1.dp
                },
                if (selected) colors.accent else colors.chipBorder,
                shape,
            )
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(22.dp).border(2.dp, if (selected) colors.accent else colors.ink2, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(11.dp).clipFill(colors.accent, CircleShape))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
        }
    }
}
