package com.retro99.books.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.books.ui.model.BookUiModel
import com.retro99.catalogue.domain.CatalogueAddition
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.first
import resources.translations.catalogue_dismiss
import resources.translations.library_catalogue_added_many
import resources.translations.library_catalogue_added_one
import resources.translations.library_catalogue_added_outside_many
import resources.translations.library_catalogue_added_outside_one
import resources.translations.library_catalogue_show_all
import resources.translations.library_catalogue_visit_detail
import resources.translations.library_catalogue_visit_title

/** Wait for the Library observation to include an import before deciding whether its view hides it. */
internal fun BooksListViewState.hiddenCatalogueAdditions(additions: List<CatalogueAddition>): List<CatalogueAddition> {
    if (additions.isEmpty() || isLoading || error != null || revealedBookId != null) return emptyList()
    val shown = filteredBooks
    return additions.filter { addition ->
        libraryRowFor(addition.libraryBookId)?.let { it !in shown } == true
    }
}

internal data class ShelfAdditions(val pending: List<CatalogueAddition>, val onSeen: (List<String>) -> Unit, val reveal: String?, val editionSource: String?)
internal val LocalShelfAdditions = staticCompositionLocalOf<ShelfAdditions?> { null }

@Composable
internal fun rememberShelfAdditions(
    state: BooksListViewState,
    pending: List<CatalogueAddition>,
    onSeen: (List<String>) -> Unit,
    sourceNameForBook: suspend (String) -> String?,
): ShelfAdditions {
    val ambiguousId = remember(state.books, state.revealedBookId) {
        state.revealedBookId?.takeIf { id ->
            val target = state.libraryRowFor(id)
            target != null && state.books.any { it !== target && it.title.trim().equals(target.title.trim(), ignoreCase = true) }
        }
    }
    val incoming = pending.firstOrNull { it.libraryBookId == ambiguousId }?.sourceName
    var source by remember(ambiguousId) { mutableStateOf(incoming) }
    LaunchedEffect(ambiguousId, incoming) {
        if (ambiguousId != null && source == null) source = incoming ?: sourceNameForBook(ambiguousId)
    }
    return ShelfAdditions(pending, onSeen, state.revealedBookId, source)
}

/** The same caption is part of the clickable row's spoken name in native and web renderers. */
@Composable
fun CatalogueEditionSubtitle(book: BookUiModel) {
    val shelf = LocalShelfAdditions.current ?: return
    val source = shelf.editionSource ?: return
    if (shelf.reveal?.let(book::includesLibraryCopy) == true) {
        Text(source, style = Ember.type.meta, color = Ember.colors.ink2)
    }
}

/** Lazy containers may compose a book offscreen. Consume only a copy actually seen on the shelf. */
@Composable
fun Modifier.catalogueShelfBook(book: BookUiModel): Modifier {
    val visit = LocalShelfAdditions.current ?: return this
    val focused = visit.reveal?.takeIf(book::includesLibraryCopy)
    val ids = visit.pending.mapNotNull { it.libraryBookId.takeIf(book::includesLibraryCopy) }
    if (focused == null && ids.isEmpty()) return this
    val requester = remember { FocusRequester() }
    var tookFocus by rememberSaveable(focused) { mutableStateOf(false) }
    val highlight = if (focused == null) Modifier else Modifier.background(Ember.colors.surfaceSelected).focusRequester(requester)
    return this.then(highlight).onVisibilityChanged(0L, 0.5f) { visible ->
        if (visible) {
            if (ids.isNotEmpty()) visit.onSeen(ids)
            if (focused != null && !tookFocus) {
                tookFocus = true
                requester.requestFocus()
            }
        }
    }
}

/** Each renderer supplies its displayed order and its own leading items, including sticky headers. */
@Composable
fun RevealCatalogueShelfRow(
    state: BooksListViewState,
    books: List<BookUiModel>,
    leadingItems: Int,
    viewportHeight: () -> Int,
    scroll: suspend (index: Int, offset: Int) -> Unit,
) {
    val id = state.revealedBookId ?: return
    var placed by rememberSaveable(id) { mutableStateOf(false) }
    val index = if (placed || state.isLoading) -1 else books.indexOfFirst { it.includesLibraryCopy(id) }
    LaunchedEffect(id, index) {
        if (index >= 0) {
            val height = snapshotFlow(viewportHeight).first { it > 0 }
            scroll(leadingItems + index, -height / 3)
            placed = true
        }
    }
}

@Composable
internal fun TemporaryAllBooksExplanation() {
    StatusLine(
        spec = StatusLineSpec<Unit>(
            kind = StatusKind.Note,
            icon = Icons.Outlined.Info,
            headline = StatusText(StringRes.library_catalogue_visit_title),
            detail = listOf(StatusText(StringRes.library_catalogue_visit_detail)),
        ),
        onAction = {},
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
    )
}

@Composable
internal fun CatalogueAdditionNotice(additions: List<CatalogueAddition>, onShow: (String) -> Unit, onDismiss: (List<String>) -> Unit) {
    val single = additions.singleOrNull()
    StatusLine(
        spec = StatusLineSpec(
            kind = StatusKind.Note,
            icon = Icons.Outlined.CheckCircle,
            headline = if (single == null) StatusText(StringRes.library_catalogue_added_many, listOf(additions.size))
                else StatusText(StringRes.library_catalogue_added_one, listOf(single.title)),
            detail = listOf(if (single == null) StatusText(StringRes.library_catalogue_added_outside_many)
                else StatusText(StringRes.library_catalogue_added_outside_one, listOf(single.sourceName))),
            fix = StatusButton(StatusText(StringRes.library_catalogue_show_all), true),
            second = StatusButton(StatusText(StringRes.catalogue_dismiss), false),
        ),
        onAction = { show -> if (show) onShow(additions.first().libraryBookId) else onDismiss(additions.map { it.libraryBookId }) },
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        boxed = true, fixStyle = EmberButtonStyle.Text,
    )
}
