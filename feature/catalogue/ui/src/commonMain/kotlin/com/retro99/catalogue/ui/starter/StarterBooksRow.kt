package com.retro99.catalogue.ui.starter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.catalogue.ui.cover.CatalogueCover
import com.retro99.server.api.PublicCatalogueSources
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.starter_books_from
import resources.translations.starter_books_offline
import resources.translations.starter_books_title

/** Opens a shipped edition on its publication page without network access. */
@Composable
fun StarterBooksRow(
    onOpenCatalogue: (sourceId: String, pageRef: String?) -> Unit,
    onGetBooks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: StarterBooksViewModel = koinViewModel()
    val state by viewModel.state.collectAsState()
    LaunchedEffect(state.destination) {
        when (val destination = state.destination ?: return@LaunchedEffect) {
            is StarterBookDestination.Catalogue -> onOpenCatalogue(destination.sourceId, destination.pageRef)
            StarterBookDestination.GetBooks -> onGetBooks()
        }
        viewModel.destinationHandled()
    }
    StarterBooksRowContent(state, onOpen = viewModel::open, modifier = modifier)
}

@Composable
fun StarterBooksRowContent(
    state: StarterBooksViewState,
    onOpen: (StarterBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.books.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(
            stringResource(StringRes.starter_books_title),
            style = Ember.type.screenTitle.copy(fontSize = 20.sp, lineHeight = 26.sp),
            color = Ember.colors.ink,
            modifier = Modifier.padding(horizontal = Side).semantics { heading() },
        )
        Text(
            stringResource(StringRes.starter_books_from, PublicCatalogueSources.bundled.name, stringResource(StringRes.starter_books_offline)),
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = Ember.colors.ink2,
            modifier = Modifier.padding(horizontal = Side).padding(top = 2.dp),
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Side).padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.books.forEach { book ->
                Column(
                    Modifier.width(96.dp)
                        .clickable(enabled = state.destination == null, role = Role.Button) { onOpen(book) }
                        .clearAndSetSemantics { contentDescription = "${book.title}, ${book.author}" },
                ) {
                    CatalogueCover(
                        null,
                        book.title,
                        Modifier.size(width = 96.dp, height = 140.dp),
                        // Web cover typography can break long words. The title below names the book.
                        showTitle = !isWebPlatform(),
                    )
                    Text(book.title, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold), color = Ember.colors.ink, modifier = Modifier.padding(top = 6.dp))
                    Text(book.author, style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2)
                }
            }
        }
    }
}

/** The catalogue shelf's side margin, so the row lines up with the shelf it leads to. */
private val Side = 20.dp
