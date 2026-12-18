package com.retro99.books.ui.links

import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import com.retro99.base.ui.compose.CentredPage
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.columnPadding
import com.retro99.base.ui.compose.centredMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.LoadingScreen
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.books.ui.components.BookItemCard
import com.retro99.books.ui.components.BookSearchBar
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.Res
import resources.translations.books_search_clear
import resources.translations.books_search_none_title
import resources.translations.general_back
import resources.translations.general_ok
import resources.translations.positions_try_again
import resources.translations.link_error_same_source
import resources.translations.link_picker_catalogue_error
import resources.translations.link_picker_empty_body
import resources.translations.link_picker_empty_title
import resources.translations.link_picker_guidance
import resources.translations.link_picker_no_results_body
import resources.translations.link_picker_title

/** "Same book as…": lists books on other sources; picking one links it to the book. */
@Composable
fun LinkPickerScreen(
    serverId: String,
    bookUuid: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LinkPickerViewModel = koinViewModel {
        parametersOf(serverId, bookUuid, onBack)
    },
) {
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        when {
            viewState.isLoading -> LoadingScreen()
            else -> LinkPickerScreenContent(
                viewState = viewState,
                searchFieldState = viewModel.searchFieldState,
                intentDispatcher = intentDispatcher,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkPickerScreenContent(
    viewState: LinkPickerViewState,
    searchFieldState: TextFieldState,
    intentDispatcher: IntentDispatcher<LinkPickerIntent>,
    modifier: Modifier = Modifier,
) {
    val errorMessage = when {
        viewState.linkFailureMessage != null -> viewState.linkFailureMessage
        viewState.sameSourceError != null -> stringResource(
            StringRes.link_error_same_source,
            viewState.sameSourceError.label(),
        )
        viewState.error != null -> stringResource(viewState.error.toStringRes())
        else -> null
    }
    if (viewState.pendingBook != null && viewState.currentBook != null) {
        LinkConfirmationSheet(viewState.currentBook, viewState.pendingBook, viewState.isLinking, errorMessage,
            onDismiss = { intentDispatcher(LinkPickerIntent.OnDismissConfirmation) },
            onConfirm = { intentDispatcher(LinkPickerIntent.OnConfirmLink) })
    } else if (errorMessage != null) {
        LinkPickerNotice(errorMessage) { intentDispatcher(LinkPickerIntent.OnErrorDismissed) }
    }

    CentredPage {
        Scaffold(
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            modifier = modifier,
        ) { paddingValues ->
            // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes that slot after the content, so Tab reached the body before Back (QA-BUG-1066).
            // Scaffold's content padding no longer holds the bar's height; the body takes the other insets as before.
            Column(Modifier.fillMaxSize()) {
            EmberTopBar(
                title = stringResource(StringRes.link_picker_title),
                onBack = { intentDispatcher(LinkPickerIntent.OnBackClicked) },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(paddingValues),
            ) {
                Text(
                    text = stringResource(StringRes.link_picker_guidance),
                    modifier = Modifier.centredMaxWidth(contentMaxWidth)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                )
                BookSearchBar(
                    searchFieldState = searchFieldState,
                    isVisible = false,
                    modifier = Modifier
                        .centredMaxWidth(contentMaxWidth)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val filteredBooks = viewState.filteredBooks
                if (linkPickerIsEmpty(viewState)) {
                    EmberEmptyState(
                        title = stringResource(StringRes.link_picker_empty_title),
                        message = stringResource(StringRes.link_picker_empty_body),
                    )
                } else BoxWithConstraints {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = columnPadding(contentMaxWidth, vertical = 8.dp),
                    ) {
                        if (viewState.catalogueFailures.isNotEmpty()) item("catalogue-error") {
                            Column(Modifier.padding(16.dp)) {
                                val count = viewState.catalogueFailures.size
                                Text(pluralStringResource(Res.plurals.link_picker_catalogue_error, count, count))
                                EmberButton(
                                    text = stringResource(StringRes.positions_try_again),
                                    onClick = { intentDispatcher(LinkPickerIntent.OnRetry) },
                                    style = EmberButtonStyle.Text,
                                )
                            }
                        }
                        if (viewState.books.isNotEmpty() && filteredBooks.isEmpty()) item("no-search-results") {
                            EmberEmptyState(
                                title = stringResource(StringRes.books_search_none_title, viewState.searchQuery.trim()),
                                message = stringResource(StringRes.link_picker_no_results_body),
                                actionLabel = stringResource(StringRes.books_search_clear),
                                onAction = { searchFieldState.setTextAndPlaceCursorAtEnd("") },
                            )
                        }
                        items(
                            items = filteredBooks,
                            key = { book -> "${book.serverId}:${book.uuid}" },
                        ) { book ->
                            BookItemCard(
                                book = book,
                                isFavorite = false,
                                onClick = {
                                    intentDispatcher(
                                        LinkPickerIntent.OnBookPicked(book.serverId, book.uuid),
                                    )
                                },
                                onFavoriteClick = {},
                                showFavorite = false,
                                highlightQuery = viewState.searchQuery.trim(),
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

/** No other source has a book to link to: the screen says so with a next step instead of a blank page (QA-BUG-2273). A failed source shows its own error, not this. */
internal fun linkPickerIsEmpty(viewState: LinkPickerViewState): Boolean =
    !viewState.isLoading && viewState.books.isEmpty() && viewState.catalogueFailures.isEmpty()

@Composable
internal fun LinkPickerNotice(message: String, onDismiss: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = "",
        body = AnnotatedString(message),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_ok),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
        ),
    )
}
