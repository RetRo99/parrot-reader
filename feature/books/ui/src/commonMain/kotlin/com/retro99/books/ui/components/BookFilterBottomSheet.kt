package com.retro99.books.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import resources.translations.books_filter_more
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.server.ServerType
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.books.domain.model.BookHome
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.expandedState
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_filter_all
import resources.translations.books_filter_audiobook
import resources.translations.books_filter_cached
import resources.translations.books_filter_ebook
import resources.translations.books_filter_favorites
import resources.translations.books_filter_format
import resources.translations.books_filter_in_progress
import resources.translations.books_filter_in_series
import resources.translations.books_filter_on_this_device
import resources.translations.books_filter_readaloud
import resources.translations.books_filter_reset
import resources.translations.books_filter_sheet_title
import resources.translations.books_filter_show_only
import resources.translations.books_media_comic
import resources.translations.shelves_tags
import resources.translations.books_media_pdf
import resources.translations.books_filter_source

internal val SHOW_ONLY_FILTERS = listOf(
    BookQuickFilter.FAVORITES,
    BookQuickFilter.IN_PROGRESS,
    BookQuickFilter.CACHED,
    BookQuickFilter.IN_SERIES,
)

internal val FORMAT_FILTERS = listOf(
    BookQuickFilter.HAS_EBOOK,
    BookQuickFilter.HAS_AUDIOBOOK,
    BookQuickFilter.HAS_READALOUD,
    BookQuickFilter.HAS_PDF,
    BookQuickFilter.HAS_COMIC,
)

/** The Filters popover's content (web and tablets, 600–1023): choices apply at once, so no "Show books" button. */
@Composable
internal fun FilterSheetContent(
    filterState: BookFilterState,
    availableHomes: List<BookHome>,
    onFilterToggle: (BookQuickFilter) -> Unit,
    onHomeFilterChanged: (BookHome?) -> Unit,
    onClearAllFilters: () -> Unit,
    /** The reader's own book tags; one can be picked, and it narrows the other filters (AND). */
    tags: List<String> = emptyList(),
    onTagSelected: (String?) -> Unit = {},
) {
    val colors = Ember.colors
    val type = Ember.type

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(StringRes.books_filter_sheet_title),
                style = type.screenTitle.copy(fontSize = 22.sp),
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClearAllFilters)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(StringRes.books_filter_reset),
                    style = type.label.copy(fontSize = 15.sp),
                    color = colors.accentText,
                )
            }
        }

        FilterGroups(filterState, availableHomes, onFilterToggle, onHomeFilterChanged, tags, onTagSelected)
    }
}

/** Source, Show only, Format and Tags; [hideInProgress] at Compact, where the Reading chip does that job. */
@Composable
internal fun FilterGroups(
    filterState: BookFilterState,
    availableHomes: List<BookHome>,
    onFilterToggle: (BookQuickFilter) -> Unit,
    onHomeFilterChanged: (BookHome?) -> Unit,
    tags: List<String>,
    onTagSelected: (String?) -> Unit,
    hideInProgress: Boolean = false,
    /** Compact's sheet: Source, Format and Tags sit behind one More filters row (QA-BUG-2266). */
    foldMore: Boolean = false,
    includeFormat: Boolean = true,
) {
    var more by remember { mutableStateOf(!foldMore) }
    if (foldMore) {
        val moreLabel = stringResource(StringRes.books_filter_more)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp)
                .clickable(role = Role.Button) { more = !more }
                .semantics { contentDescription = moreLabel }
                .expandedState(more),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(moreLabel, style = Ember.type.cardTitle, color = Ember.colors.ink, modifier = Modifier.weight(1f))
            Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = Ember.colors.ink2)
        }
    }
    if (more) {
        FilterSection(title = stringResource(StringRes.books_filter_source)) {
            EmberChip(
                label = stringResource(StringRes.books_filter_all),
                selected = filterState.homeFilter == null,
                onClick = { onHomeFilterChanged(null) },
                role = Role.RadioButton,
            )
            availableHomes.forEach { home ->
                EmberChip(
                    label = home.sourceLabel(),
                    selected = filterState.homeFilter == home,
                    onClick = { onHomeFilterChanged(home) },
                    role = Role.RadioButton,
                )
            }
        }

        FilterSection(title = stringResource(StringRes.books_filter_show_only)) {
            SHOW_ONLY_FILTERS.filter { !hideInProgress || it != BookQuickFilter.IN_PROGRESS }.forEach { filter ->
                EmberChip(
                    label = stringResource(filter.labelRes),
                    selected = filter in filterState.activeQuickFilters,
                    onClick = { onFilterToggle(filter) },
                )
            }
        }

        if (includeFormat) FormatFilterChips(filterState, onFilterToggle)

        TagFilterChips(tags, filterState.tag, onTagSelected)
    }
}

@Composable
internal fun FormatFilterChips(filterState: BookFilterState, onFilterToggle: (BookQuickFilter) -> Unit) {
    FilterSection(title = stringResource(StringRes.books_filter_format)) {
        FORMAT_FILTERS.forEach { filter ->
            EmberChip(
                label = stringResource(filter.labelRes),
                selected = filter in filterState.activeQuickFilters,
                onClick = { onFilterToggle(filter) },
            )
        }
    }
}

/**
 * The Tags picker: "All" and the reader's tags as radio chips. One tag narrows the other filters
 * (AND). Nothing shows while no book has a tag. Shared by the Filters sheet, popover and column.
 */
@Composable
internal fun TagFilterChips(
    tags: List<String>,
    selectedTag: String?,
    onTagSelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tags.isEmpty()) return
    FilterSection(title = stringResource(StringRes.shelves_tags), modifier) {
        EmberChip(
            label = stringResource(StringRes.books_filter_all),
            selected = selectedTag == null,
            onClick = { onTagSelected(null) },
            role = Role.RadioButton,
        )
        tags.forEach { tag ->
            EmberChip(
                label = tag,
                selected = selectedTag.equals(tag, ignoreCase = true),
                onClick = { onTagSelected(tag) },
                role = Role.RadioButton,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    EmberSectionLabel(
        text = title,
        modifier = modifier.padding(top = 14.dp, bottom = 6.dp),
    )
    FlowRow(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

@Composable
internal fun BookHome.sourceLabel(): String = when (homeShown(this, LocalCloudBookStorageEnabled.current)) {
    BookHome.ThisDevice -> stringResource(StringRes.books_filter_on_this_device)
    BookHome.ParrotCloud -> ServerType.ParrotCloud.displayName
    BookHome.Storyteller -> ServerType.Storyteller.displayName
    BookHome.Audiobookshelf -> ServerType.Audiobookshelf.displayName
    BookHome.Dropbox -> ServerType.Dropbox.displayName
}

internal val BookQuickFilter.labelRes: StringResource
    get() = when (this) {
        BookQuickFilter.FAVORITES -> StringRes.books_filter_favorites
        BookQuickFilter.IN_PROGRESS -> StringRes.books_filter_in_progress
        BookQuickFilter.CACHED -> StringRes.books_filter_cached
        BookQuickFilter.HAS_EBOOK -> StringRes.books_filter_ebook
        BookQuickFilter.HAS_AUDIOBOOK -> StringRes.books_filter_audiobook
        BookQuickFilter.HAS_READALOUD -> StringRes.books_filter_readaloud
        BookQuickFilter.HAS_PDF -> StringRes.books_media_pdf
        BookQuickFilter.HAS_COMIC -> StringRes.books_media_comic
        BookQuickFilter.IN_SERIES -> StringRes.books_filter_in_series
    }
