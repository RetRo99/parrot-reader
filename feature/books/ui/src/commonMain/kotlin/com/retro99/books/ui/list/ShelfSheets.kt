package com.retro99.books.ui.list

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Reorder
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberAnchoredMenu
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberDialogSize
import com.retro99.base.ui.compose.EmberMenuDivider
import com.retro99.base.ui.compose.EmberMenuHeader
import com.retro99.base.ui.compose.EmberMenuItem
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.emberDialogKeyFact
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.general_cancel
import resources.translations.shelves_books
import resources.translations.shelves_create
import resources.translations.shelves_delete
import resources.translations.shelves_delete_action
import resources.translations.shelves_delete_body_n
import resources.translations.shelves_delete_title
import resources.translations.shelves_done
import resources.translations.shelves_duplicate
import resources.translations.shelves_manage_subtitle
import resources.translations.shelves_name
import resources.translations.shelves_new
import resources.translations.books_library_add_to_this_shelf
import resources.translations.shelves_new_helper
import resources.translations.shelves_new_helper_synced
import resources.translations.shelves_rename
import resources.translations.shelves_rename_helper
import resources.translations.shelves_rename_subtitle
import resources.translations.shelves_rename_title
import resources.translations.shelves_reorder
import resources.translations.shelves_reorder_body
import resources.translations.shelves_reorder_down
import resources.translations.shelves_reorder_move
import resources.translations.shelves_reorder_position
import resources.translations.shelves_reorder_shelves
import resources.translations.shelves_reorder_shelves_body
import resources.translations.shelves_reorder_shelves_subtitle
import resources.translations.shelves_reorder_subtitle
import resources.translations.shelves_reorder_title
import resources.translations.shelves_reorder_up
import resources.translations.shelves_save
import resources.translations.shelves_smart_make
import resources.translations.shelves_smart_make_sub

/** "New shelf": a name, made on Create shelf or the keyboard's Done. */
@Composable
internal fun NewShelfSheet(
    shelves: List<UserShelf>,
    parrotActive: Boolean,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
    onMakeSmart: (() -> Unit)? = null,
) {
    ShelfNameSheet(
        title = stringResource(StringRes.shelves_new),
        helper = stringResource(if (parrotActive) StringRes.shelves_new_helper_synced else StringRes.shelves_new_helper),
        confirmLabel = stringResource(StringRes.shelves_create),
        initial = "",
        takenNames = shelves.map { it.name },
        onConfirm = { name -> onCreate(name); onDismiss() },
        onDismiss = onDismiss,
        extra = onMakeSmart?.let { make ->
            {
                HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
                EmberSettingRow(
                    title = stringResource(StringRes.shelves_smart_make),
                    subtitle = stringResource(StringRes.shelves_smart_make_sub),
                    icon = Icons.Outlined.FilterList,
                    onClick = { onDismiss(); make() },
                )
            }
        },
    )
}

/** True when [name] (trimmed) is already a shelf's name, ignoring case. */
internal fun isDuplicateShelfName(name: String, takenNames: List<String>): Boolean =
    takenNames.any { it.equals(name.trim(), ignoreCase = true) }

@Composable
private fun ShelfNameSheet(
    title: String,
    helper: String,
    confirmLabel: String,
    initial: String,
    takenNames: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    var name by remember { mutableStateOf(initial) }
    val duplicate = isDuplicateShelfName(name, takenNames)
    val canSave = name.isNotBlank() && !duplicate
    val focus = remember { FocusRequester() }
    // Only an empty field takes focus: EmberTextField takes a String, so a focused prefilled one puts the cursor first.
    if (initial.isEmpty()) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Wide web: a small dialog that a click outside does not close, so a typed name is not lost.
    EmberBottomSheet(onDismiss = onDismiss, dialogSize = EmberDialogSize.S, dismissOnClickOutside = false) {
        SheetColumn {
            SheetTitle(title)
            EmberTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(StringRes.shelves_name),
                helperText = helper,
                isError = duplicate,
                errorText = stringResource(StringRes.shelves_duplicate),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onConfirm(name.trim()) }),
                focusRequester = focus,
            )
            EmberButton(
                text = confirmLabel,
                onClick = { onConfirm(name.trim()) },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
            )
            EmberButton(text = stringResource(StringRes.general_cancel), onClick = onDismiss, style = EmberButtonStyle.Text, modifier = Modifier.fillMaxWidth())
            extra?.invoke()
        }
    }
}

private enum class ManageStep { Menu, Rename, Reorder, ReorderShelves, Delete }

/**
 * Long-press a shelf chip: rename, reorder its books, reorder all shelves, delete it. On wide web its first step is a
 * menu by the control that opened it: compose this inside the Box that holds that control.
 */
@Composable
internal fun ManageShelfSheet(
    shelf: UserShelf,
    shelves: List<UserShelf>,
    books: List<BookUiModel>,
    parrotActive: Boolean,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    onDismiss: () -> Unit,
    onAddBooks: (() -> Unit)? = null,
) {
    var step by remember { mutableStateOf(ManageStep.Menu) }
    val libraryUuids = remember(books) { books.mapTo(HashSet()) { it.uuid } }
    val count = shelf.bookUuids.count { it in libraryUuids }
    val countText = pluralStringResource(Res.plurals.shelves_books, count, count)
    when (step) {
        ManageStep.Menu -> if (LocalWebPointerLayout.current && onAddBooks == null) {
            EmberAnchoredMenu(onDismiss = onDismiss, width = 240.dp, label = shelf.name) {
                EmberMenuHeader(stringResource(StringRes.shelves_manage_subtitle, shelf.name))
                EmberMenuItem(stringResource(StringRes.shelves_rename), onClick = { step = ManageStep.Rename })
                if (count > 1) {
                    EmberMenuItem(stringResource(StringRes.shelves_reorder), onClick = { step = ManageStep.Reorder })
                }
                if (shelves.size > 1) {
                    EmberMenuItem(stringResource(StringRes.shelves_reorder_shelves), onClick = { step = ManageStep.ReorderShelves })
                }
                EmberMenuDivider()
                EmberMenuItem(stringResource(StringRes.shelves_delete_action), onClick = { step = ManageStep.Delete }, destructive = true)
            }
        } else EmberBottomSheet(onDismiss = onDismiss) {
            SheetColumn {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SheetTitle(shelf.name)
                    Text(
                        if (parrotActive) countText else stringResource(StringRes.shelves_manage_subtitle, countText),
                        style = Ember.type.meta,
                        color = Ember.colors.ink2,
                    )
                }
                Column {
                    if (onAddBooks != null) EmberSettingRow(
                        title = stringResource(StringRes.books_library_add_to_this_shelf),
                        subtitle = null, icon = Icons.Outlined.Add, onClick = onAddBooks,
                    )
                    EmberSettingRow(
                        title = stringResource(StringRes.shelves_rename),
                        subtitle = stringResource(StringRes.shelves_rename_subtitle),
                        icon = Icons.Outlined.Edit,
                        onClick = { step = ManageStep.Rename },
                    )
                    if (count > 1) {
                        EmberSettingRow(
                            title = stringResource(StringRes.shelves_reorder),
                            subtitle = stringResource(StringRes.shelves_reorder_subtitle),
                            icon = Icons.Outlined.SwapVert,
                            onClick = { step = ManageStep.Reorder },
                        )
                    }
                    if (shelves.size > 1) {
                        EmberSettingRow(
                            title = stringResource(StringRes.shelves_reorder_shelves),
                            subtitle = stringResource(StringRes.shelves_reorder_shelves_subtitle),
                            icon = Icons.Outlined.Reorder,
                            onClick = { step = ManageStep.ReorderShelves },
                        )
                    }
                }
                HorizontalDivider(thickness = Ember.style.border, color = Ember.colors.line)
                EmberButton(
                    text = stringResource(StringRes.shelves_delete_action),
                    onClick = { step = ManageStep.Delete },
                    style = EmberButtonStyle.Outline,
                    destructive = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        ManageStep.Rename -> ShelfNameSheet(
            title = stringResource(StringRes.shelves_rename_title),
            helper = stringResource(StringRes.shelves_rename_helper),
            confirmLabel = stringResource(StringRes.shelves_save),
            initial = shelf.name,
            takenNames = shelves.filter { it.id != shelf.id }.map { it.name },
            onConfirm = { name -> intentDispatcher(BooksListIntent.OnRenameShelf(shelf.id, name)); onDismiss() },
            onDismiss = onDismiss,
        )
        ManageStep.Reorder -> ReorderShelfSheet(
            shelf = shelf,
            books = books,
            onReorder = { order -> intentDispatcher(BooksListIntent.OnReorderShelfBooks(shelf.id, order)) },
            onDismiss = onDismiss,
        )
        ManageStep.ReorderShelves -> ReorderShelvesSheet(
            shelves = shelves,
            books = books,
            onReorder = { order -> intentDispatcher(BooksListIntent.OnReorderShelves(order)) },
            onDismiss = onDismiss,
        )
        ManageStep.Delete -> {
            val body = pluralStringResource(Res.plurals.shelves_delete_body_n, count, count)
            val start = body.indexOf(countText)
            val keyFact = emberDialogKeyFact()
            EmberDialog(
                onDismissRequest = onDismiss,
                title = stringResource(StringRes.shelves_delete_title, shelf.name),
                body = buildAnnotatedString {
                    append(body)
                    if (start >= 0) addStyle(keyFact, start, start + countText.length)
                },
                actions = listOf(
                    EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
                    EmberDialogAction(
                        stringResource(StringRes.shelves_delete),
                        style = EmberDialogActionStyle.Destructive,
                        onClick = { intentDispatcher(BooksListIntent.OnDeleteShelf(shelf.id)); onDismiss() },
                    ),
                ),
            )
        }
    }
}

/** Moves the item at [from] to [to]; out-of-range moves change nothing. */
internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    if (from !in indices || to !in indices || from == to) this
    else toMutableList().apply { add(to, removeAt(from)) }

/**
 * "Reorder books": numbered rows with a drag handle. TalkBack moves a book with the handle's
 * Move up / Move down actions. Every move is saved at once; Done closes.
 */
@Composable
internal fun ReorderShelfSheet(
    shelf: UserShelf,
    books: List<BookUiModel>,
    onReorder: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val byUuid = remember(books) { books.associateBy { it.uuid } }
    ReorderSheet(
        title = stringResource(StringRes.shelves_reorder_title, shelf.name),
        body = stringResource(StringRes.shelves_reorder_body),
        // Books no longer in the library stay on the shelf behind these (see reorderShelfBooks).
        initial = remember(shelf.id) { shelf.bookUuids.filter { it in byUuid } },
        name = { byUuid.getValue(it).title },
        onReorder = onReorder,
        onDismiss = onDismiss,
    ) { uuid ->
        val book = byUuid.getValue(uuid)
        EmberCover(
            data = book.coverUrl,
            cacheKey = book.uuid,
            contentDescription = null,
            fallbackLabel = book.title,
            modifier = Modifier.size(width = 36.dp, height = 54.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(book.title, style = Ember.type.bookTitle, color = Ember.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            book.authors.firstOrNull()?.let { author ->
                Text(author, style = Ember.type.author, color = Ember.colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** "Reorder shelves": the same drag rows as Reorder books, one per shelf with its book count. */
@Composable
internal fun ReorderShelvesSheet(
    shelves: List<UserShelf>,
    books: List<BookUiModel>,
    onReorder: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val byId = remember(shelves) { shelves.associateBy { it.id } }
    val libraryUuids = remember(books) { books.mapTo(HashSet()) { it.uuid } }
    ReorderSheet(
        title = stringResource(StringRes.shelves_reorder_shelves),
        body = stringResource(StringRes.shelves_reorder_shelves_body),
        initial = remember { shelves.map { it.id } },
        name = { byId[it]?.name.orEmpty() },
        onReorder = onReorder,
        onDismiss = onDismiss,
    ) { id ->
        val count = byId[id]?.bookUuids.orEmpty().count { it in libraryUuids }
        Column(Modifier.weight(1f)) {
            Text(byId[id]?.name.orEmpty(), style = Ember.type.bookTitle, color = Ember.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(Res.plurals.shelves_books, count, count), style = Ember.type.author, color = Ember.colors.ink2, maxLines = 1)
        }
    }
}

@Composable
private fun ReorderSheet(
    title: String,
    body: String,
    initial: List<String>,
    name: (String) -> String,
    onReorder: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    row: @Composable RowScope.(String) -> Unit,
) {
    var order by remember { mutableStateOf(initial) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowHeight = 72.dp
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }
    fun move(id: String, by: Int): Boolean {
        val from = order.indexOf(id)
        val next = order.moved(from, from + by)
        if (next === order) return false
        order = next
        return true
    }
    val upLabel = stringResource(StringRes.shelves_reorder_up)
    val downLabel = stringResource(StringRes.shelves_reorder_down)
    EmberBottomSheet(
        onDismiss = onDismiss,
        footer = {
            EmberButton(
                text = stringResource(StringRes.shelves_done),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SheetTitle(title)
            Text(body, style = Ember.type.meta, color = Ember.colors.ink2)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            order.forEachIndexed { index, id ->
                key(id) {
                    val isDragged = dragging == id
                    val position = stringResource(StringRes.shelves_reorder_position, name(id), index + 1, order.size)
                    val moveLabel = stringResource(StringRes.shelves_reorder_move, name(id))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rowHeight)
                            .zIndex(if (isDragged) 1f else 0f)
                            .graphicsLayer { translationY = if (isDragged) dragOffset else 0f },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = position },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                "${index + 1}",
                                style = Ember.type.meta.copy(fontSize = 15.sp),
                                color = Ember.colors.ink2,
                                modifier = Modifier.width(20.dp),
                            )
                            row(id)
                        }
                        if (LocalWebPointerLayout.current) {
                            IconButton(
                                onClick = { if (move(id, -1)) onReorder(order) },
                                enabled = index > 0,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = upLabel)
                            }
                            IconButton(
                                onClick = { if (move(id, 1)) onReorder(order) },
                                enabled = index < order.lastIndex,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = downLabel)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .pointerInput(id) {
                                    detectVerticalDragGestures(
                                        onDragStart = { dragging = id; dragOffset = 0f },
                                        onDragEnd = { dragging = null; dragOffset = 0f; onReorder(order) },
                                        onDragCancel = { dragging = null; dragOffset = 0f; onReorder(order) },
                                        onVerticalDrag = { change, dy ->
                                            change.consume()
                                            dragOffset += dy
                                            // Past half a row, the item swaps with its neighbour.
                                            if (dragOffset > rowPx / 2 && move(id, 1)) dragOffset -= rowPx
                                            if (dragOffset < -rowPx / 2 && move(id, -1)) dragOffset += rowPx
                                        },
                                    )
                                }
                                .semantics {
                                    contentDescription = moveLabel
                                    customActions = listOf(
                                        CustomAccessibilityAction(upLabel) { move(id, -1).also { if (it) onReorder(order) } },
                                        CustomAccessibilityAction(downLabel) { move(id, 1).also { if (it) onReorder(order) } },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.DragHandle, contentDescription = null, tint = Ember.colors.ink2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SheetColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
internal fun SheetTitle(text: String) {
    Text(
        text = text,
        style = Ember.type.screenTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
        color = Ember.colors.ink,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
}
