package com.retro99.parrot.web

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.github.michaelbull.result.getOrElse
import com.retro99.reader.domain.usecase.ObserveAllBooksWithProgressUseCase
import kotlinx.coroutines.flow.first
import com.retro99.home.ui.navigation.CurrentlyReadingUiModel
import com.retro99.home.ui.navigation.HomeDestination
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close
import resources.translations.home_tab_series
import resources.translations.home_tab_settings
import resources.translations.home_tab_statistics
import resources.translations.web_command_actions
import resources.translations.web_command_add
import resources.translations.web_command_books
import resources.translations.web_command_continue
import resources.translations.web_command_go_to
import resources.translations.web_command_label
import resources.translations.web_command_nothing
import resources.translations.web_command_open_book
import resources.translations.web_command_placeholder
import resources.translations.web_command_shortcut_bar
import resources.translations.web_command_shortcut_close
import resources.translations.web_command_shortcut_search
import resources.translations.web_command_shortcuts
import resources.translations.web_command_theme
import resources.translations.web_site_library
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.selectedRowText

private class Command(
    val section: String,
    val icon: ImageVector,
    val label: String,
    val book: String? = null,
    val boldLabel: Boolean = false,
    val meta: String? = null,
    val keys: List<String> = emptyList(),
    val run: () -> Unit,
)

/**
 * Ctrl+K (mockup 05): one box for books, pages and actions, each with its shortcut. Typing
 * narrows every section; arrows pick, Enter runs, Escape closes.
 */
@Composable
internal fun CommandBar(
    books: ObserveAllBooksWithProgressUseCase,
    currentlyReading: CurrentlyReadingUiModel?,
    actions: SiteActions,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    val query = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    var picked by remember { mutableIntStateOf(0) }
    val library by produceState(emptyList<Pair<String, Pair<String, String>>>()) {
        // The library's own list: books in this browser and on servers, linked copies as one.
        value = books().first().getOrElse { emptyList() }
            .map { it.book.title to (it.book.serverId to it.book.uuid) }.sortedBy { it.first.lowercase() }
    }

    val booksSection = stringResource(StringRes.web_command_books)
    val goSection = stringResource(StringRes.web_command_go_to)
    val actionsSection = stringResource(StringRes.web_command_actions)
    // The book's title follows each label, in the book font.
    val continueLabel = stringResource(StringRes.web_command_continue, "")
    val openBookLabel = stringResource(StringRes.web_command_open_book, "")
    val text = query.text.toString().trim()
    val matches = { label: String -> text.isEmpty() || label.contains(text, ignoreCase = true) }
    val all = buildList {
        currentlyReading?.takeIf { matches(it.bookTitle) }?.let { book ->
            add(Command(booksSection, Icons.Filled.PlayArrow, continueLabel, book.bookTitle, boldLabel = true,
                meta = book.totalProgression?.let { "${book.progressPercent}%" }) { actions.continueReading() })
        }
        val pages = if (text.isEmpty()) {
            library.filter { it.second == currentlyReading?.let { book -> book.serverId to book.bookUuid } }
        } else {
            library.filter { matches(it.first) }.take(5)
        }
        pages.forEach { (title, id) ->
            add(Command(booksSection, Icons.AutoMirrored.Filled.MenuBook, openBookLabel, title) {
                actions.openBook(id.first, id.second)
            })
        }
        add(Command(goSection, Icons.Filled.GridView, stringResource(StringRes.web_site_library), keys = listOf("G", "L")) { actions.openTab(HomeTab.Library) })
        add(Command(goSection, Icons.Filled.CollectionsBookmark, stringResource(StringRes.home_tab_series)) { actions.open(HomeDestination.SeriesList) })
        add(Command(goSection, Icons.Filled.BarChart, stringResource(StringRes.home_tab_statistics), keys = listOf("G", "S")) { actions.open(HomeDestination.Statistics) })
        add(Command(goSection, Icons.Filled.Settings, stringResource(StringRes.home_tab_settings)) { actions.open(HomeDestination.AppSettings) })
        add(Command(actionsSection, Icons.Filled.Add, stringResource(StringRes.web_command_add), keys = listOf("Ctrl", "O")) { actions.addFromComputer() })
        add(Command(actionsSection, Icons.Filled.Contrast, stringResource(StringRes.web_command_theme), keys = listOf("Ctrl", "Shift", "L")) { actions.switchTheme() })
        add(Command(actionsSection, Icons.Filled.Keyboard, stringResource(StringRes.web_command_shortcuts), keys = listOf("?")) { actions.showShortcuts() })
    }
    val shown = all.filter { it.book != null || matches(it.label) }
    if (picked >= shown.size) picked = (shown.size - 1).coerceAtLeast(0)
    val run = { command: Command -> onDismiss(); command.run() }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text) { picked = 0 }
    SiteDialog(onDismiss) {
        Column(
            Modifier.widthIn(max = 800.dp).fillMaxWidth().clipFill(colors.surface, RoundedCornerShape(18.dp))
                .border(1.dp, colors.line, RoundedCornerShape(18.dp)),
        ) {
            val label = stringResource(StringRes.web_command_label)
            val placeholder = stringResource(StringRes.web_command_placeholder)
            BasicTextField(
                state = query,
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionDown -> { picked = (picked + 1).coerceAtMost(shown.lastIndex); true }
                            Key.DirectionUp -> { picked = (picked - 1).coerceAtLeast(0); true }
                            Key.Enter, Key.NumPadEnter -> { shown.getOrNull(picked)?.let(run); true }
                            Key.Escape -> { onDismiss(); true }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = label },
                textStyle = TextStyle(color = colors.ink, fontSize = 26.sp, fontFamily = Ember.type.label.fontFamily),
                cursorBrush = SolidColor(colors.accent),
                lineLimits = TextFieldLineLimits.SingleLine,
                decorator = { field ->
                    Row(
                        Modifier.height(76.dp).padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Icon(Icons.Filled.Search, null, tint = colors.accentText, modifier = Modifier.size(28.dp))
                        Box(Modifier.weight(1f)) {
                            if (query.text.isEmpty()) {
                                Text(placeholder, color = colors.ink2, fontSize = 26.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
                            }
                            field()
                        }
                        Kbd("Esc", 15.sp)
                    }
                },
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 12.dp)) {
                if (shown.isEmpty()) {
                    Text(stringResource(StringRes.web_command_nothing), color = colors.ink2, fontSize = 17.sp, modifier = Modifier.padding(22.dp))
                }
                shown.forEachIndexed { index, command ->
                    if (index == 0 || shown[index - 1].section != command.section) SectionTitle(command.section)
                    CommandRow(command, picked = index == picked) { run(command) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(), color = Ember.colors.ink2, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 0.14.em,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun CommandRow(command: Command, picked: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().height(58.dp).emberFocusRing(shape, offset = (-2).dp).clipFill(if (picked) colors.navActive else colors.surface, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = picked }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
            Icon(command.icon, null, tint = if (picked) selectedRowText(colors) else colors.accentText, modifier = Modifier.size(22.dp))
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                buildAnnotatedString {
                    if (command.boldLabel) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(command.label) } else append(command.label)
                    command.book?.let { withStyle(SpanStyle(fontFamily = Ember.type.bookTitle.fontFamily)) { append(it) } }
                },
                color = if (picked) readableOnNavActive(colors, colors.ink) else colors.ink, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            command.meta?.let { Text(it, color = if (picked) readableOnNavActive(colors, colors.ink2) else colors.ink2, fontSize = 16.sp, maxLines = 1) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (if (picked && command.book != null) listOf("Enter") else command.keys).forEach { Kbd(it, 13.sp) }
        }
    }
}

/** Every key the site knows ("?"). */
@Composable
internal fun ShortcutsList(onDismiss: () -> Unit) {
    val colors = Ember.colors
    val rows = listOf(
        listOf("/") to stringResource(StringRes.web_command_shortcut_search),
        listOf("Ctrl", "K") to stringResource(StringRes.web_command_shortcut_bar),
        listOf("G", "L") to stringResource(StringRes.web_site_library),
        listOf("G", "S") to stringResource(StringRes.home_tab_statistics),
        listOf("Ctrl", "O") to stringResource(StringRes.web_command_add),
        listOf("Ctrl", "Shift", "L") to stringResource(StringRes.web_command_theme),
        listOf("?") to stringResource(StringRes.web_command_shortcuts),
        listOf("Esc") to stringResource(StringRes.web_command_shortcut_close),
    )
    val close = remember { FocusRequester() }
    LaunchedEffect(Unit) { close.requestFocus() }
    SiteDialog(onDismiss) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().clipFill(colors.surface, RoundedCornerShape(18.dp))
                .border(1.dp, colors.line, RoundedCornerShape(18.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(StringRes.web_command_shortcuts), style = Ember.type.cardTitle, color = colors.ink,
                modifier = Modifier.semantics { heading() })
            rows.forEach { (keys, what) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(what, color = colors.ink, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { keys.forEach { Kbd(it, 13.sp) } }
                }
            }
            Text(
                stringResource(StringRes.general_close), color = colors.accentText, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.End).focusRequester(close).emberFocusRing(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onDismiss).padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}

/** A dialog near the top of the window, as drawn; a click beside it or Escape closes it. */
@Composable
private fun SiteDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.padding(top = 70.dp, start = 16.dp, end = 16.dp).pointerInput(Unit) { detectTapGestures { } }) {
                content()
            }
        }
    }
}
