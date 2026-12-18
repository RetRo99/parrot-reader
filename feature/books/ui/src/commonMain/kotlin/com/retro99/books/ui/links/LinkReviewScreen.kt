package com.retro99.books.ui.links

import com.retro99.books.ui.components.homeLabel
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.Ember
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import com.retro99.base.ui.compose.CentredPage
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.columnPadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.LoadingScreen
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.EmberUndoBar
import com.retro99.books.ui.components.HomeBadge
import com.retro99.books.ui.model.LinkSuggestionUiModel
import com.retro99.books.ui.model.SuggestedBookUiModel
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.general_back
import resources.translations.general_ok
import resources.translations.link_error_same_source
import resources.translations.link_not_same_book
import resources.translations.link_review_catalogue_error
import resources.translations.link_review_failed_count
import resources.translations.link_review_failed_link
import resources.translations.link_review_failed_repeated_source
import resources.translations.link_review_link
import resources.translations.link_review_link_all_confident
import resources.translations.link_review_linked_count
import resources.translations.link_review_skip
import resources.translations.link_review_title
import resources.translations.link_review_title_author_hint
import resources.translations.link_undo_message
import resources.translations.positions_try_again
import resources.translations.saved_bar_undo

/** "Same book?": suggested pairs for the user to link, reject or skip. Plain rows for now. */
@Composable
fun LinkReviewScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LinkReviewViewModel = koinViewModel { parametersOf(onBack) },
) {
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        when {
            viewState.isLoading -> LoadingScreen()
            else -> LinkReviewScreenContent(
                viewState = viewState,
                intentDispatcher = intentDispatcher,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkReviewScreenContent(
    viewState: LinkReviewViewState,
    intentDispatcher: IntentDispatcher<LinkReviewIntent>,
    modifier: Modifier = Modifier,
) {
    val message = when {
        viewState.linkedCount != null ->
            buildString {
                append(stringResource(StringRes.link_review_linked_count, viewState.linkedCount))
                if (viewState.bulkFailures.isNotEmpty()) {
                    append(" · ")
                    append(stringResource(StringRes.link_review_failed_count, viewState.bulkFailures.size))
                    viewState.bulkFailures.forEach { failure ->
                        append('\n')
                        val source = failure.repeatedSource
                        append(
                            if (source != null) {
                                stringResource(StringRes.link_review_failed_repeated_source, failure.firstTitle, failure.secondTitle, source.label())
                            } else {
                                stringResource(StringRes.link_review_failed_link, failure.firstTitle, failure.secondTitle)
                            },
                        )
                    }
                }
            }
        viewState.sameSourceError != null -> stringResource(
            StringRes.link_error_same_source,
            viewState.sameSourceError.label(),
        )
        viewState.error != null -> stringResource(viewState.error.toStringRes())
        else -> null
    }
    if (message != null) {
        LinkReviewNotice(message, viewState.bulkFailures.isNotEmpty()) { intentDispatcher(LinkReviewIntent.OnMessageDismissed) }
    }

    CentredPage {
        Scaffold(
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            bottomBar = {
                viewState.undoLinkTitle?.let { title ->
                    LaunchedEffect(viewState.undoLinkCount) {
                        delay(6_000) // as long as Notes & highlights keeps its Undo
                        intentDispatcher(LinkReviewIntent.OnUndoLinkTimedOut)
                    }
                    EmberUndoBar(
                        message = stringResource(StringRes.link_undo_message, title),
                        undoLabel = stringResource(StringRes.saved_bar_undo),
                        onUndo = { intentDispatcher(LinkReviewIntent.OnUndoLinkClicked) },
                    )
                }
            },
            modifier = modifier,
        ) { paddingValues ->
            // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes that slot after the content, so Tab reached the body before Back (QA-BUG-1066).
            // Scaffold's content padding no longer holds the bar's height; the body takes the other insets as before.
            Column(Modifier.fillMaxSize()) {
            EmberTopBar(
                title = stringResource(StringRes.link_review_title),
                onBack = { intentDispatcher(LinkReviewIntent.OnBackClicked) },
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(paddingValues)) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = columnPadding(contentMaxWidth, horizontal = 16.dp, vertical = 8.dp),
                ) {
                    if (viewState.catalogueFailures.isNotEmpty()) item("catalogue-error") {
                        Text(stringResource(StringRes.link_review_catalogue_error))
                        EmberButton(
                            text = stringResource(StringRes.positions_try_again),
                            onClick = { intentDispatcher(LinkReviewIntent.OnRetry) },
                            style = EmberButtonStyle.Text,
                        )
                    }
                    if (viewState.confidentCount > 0) {
                        item(key = "link-all") {
                            EmberButton(
                                text = stringResource(StringRes.link_review_link_all_confident, viewState.confidentCount),
                                onClick = { intentDispatcher(LinkReviewIntent.OnLinkAllConfidentClicked) },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            )
                        }
                    }
                    items(
                        items = viewState.suggestions,
                        key = { suggestion -> suggestion.pairKey },
                    ) { suggestion ->
                        SuggestionRow(
                            suggestion = suggestion,
                            onLink = {
                                intentDispatcher(LinkReviewIntent.OnLinkClicked(suggestion.pairKey))
                            },
                            onNotSameBook = {
                                intentDispatcher(LinkReviewIntent.OnNotSameBookClicked(suggestion.pairKey))
                            },
                            onSkip = {
                                intentDispatcher(LinkReviewIntent.OnSkipClicked(suggestion.pairKey))
                            },
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    suggestion: LinkSuggestionUiModel,
    onLink: () -> Unit,
    onNotSameBook: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    // A card per pair; one filled action, Not the same book 48 dp, Skip a text button (QA-BUG-2283).
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .background(colors.surface, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SuggestedBook(book = suggestion.first)
        SuggestedBook(book = suggestion.second)
        Text(
            text = suggestion.identifierLabel ?: stringResource(StringRes.link_review_title_author_hint),
            style = Ember.type.meta,
            color = colors.ink2,
        )
        EmberButton(
            text = stringResource(StringRes.link_review_link),
            onClick = onLink,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        )
        EmberButton(
            text = stringResource(StringRes.link_not_same_book),
            onClick = onNotSameBook,
            style = EmberButtonStyle.Outline,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        )
        EmberButton(
            text = stringResource(StringRes.link_review_skip),
            onClick = onSkip,
            style = EmberButtonStyle.Text,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        )
    }
}

@Composable
private fun SuggestedBook(
    book: SuggestedBookUiModel,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = Ember.type.bookTitle,
                color = Ember.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (book.authors.isNotEmpty()) {
                Text(
                    text = book.authors.joinToString(", "),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Where this copy lives, in words.
            Text(text = homeLabel(book.home), style = Ember.type.meta, color = Ember.colors.ink2, maxLines = 1)
        }
    }
}

@Composable
internal fun LinkReviewNotice(message: String, scrollBody: Boolean, onDismiss: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = "",
        body = AnnotatedString(message),
        scrollBody = scrollBody,
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_ok),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
        ),
    )
}
