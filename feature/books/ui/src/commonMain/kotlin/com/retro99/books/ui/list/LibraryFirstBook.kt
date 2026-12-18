package com.retro99.books.ui.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.add_books_paste_row
import resources.translations.books_add_paste
import resources.translations.general_back
import resources.translations.general_cancel
import resources.translations.library_first_add
import resources.translations.library_first_added
import resources.translations.library_first_choose_file
import resources.translations.books_add_title
import resources.translations.library_first_cloud
import resources.translations.library_first_confirm
import resources.translations.library_first_heading
import resources.translations.library_first_local_browser
import resources.translations.library_first_local_device
import resources.translations.library_first_open
import resources.translations.library_first_other_ways
import resources.translations.library_first_paste
import resources.translations.library_first_skipped
import resources.translations.library_first_storage_browser
import resources.translations.library_first_storage_device
import resources.translations.library_first_title
import resources.translations.library_first_view_library
import resources.translations.library_first_welcome
import resources.translations.shelves_books

@Composable
internal fun LibraryFirstBook(
    book: BookUiModel?,
    bookCount: Int,
    onChoose: () -> Unit,
    onPaste: () -> Unit,
    onAddBooks: () -> Unit,
    onOpen: () -> Unit,
    onViewLibrary: () -> Unit,
    web: Boolean,
    linksWork: Boolean,
    modifier: Modifier = Modifier,
    connectedStatus: (@Composable () -> Unit)? = null,
    skipped: Int = 0,
) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).centredMaxWidth(840.dp).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(StringRes.library_first_heading), style = Ember.type.screenTitle, color = Ember.colors.ink,
                modifier = Modifier.semantics { heading() })
            Text(pluralStringResource(Res.plurals.shelves_books, bookCount, bookCount), style = Ember.type.meta, color = Ember.colors.ink2)
        }
        if (book == null) connectedStatus?.invoke()
        EmberCard(Modifier.padding(horizontal = 20.dp), contentPadding = 24.dp) {
            if (book == null) {
                Text(stringResource(StringRes.library_first_title), style = Ember.type.screenTitle, color = Ember.colors.ink,
                    modifier = Modifier.semantics { heading() })
                Text(stringResource(StringRes.library_first_welcome), style = Ember.type.meta, color = Ember.colors.ink2,
                    modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
                EmberButton(stringResource(StringRes.books_add_title), onAddBooks, icon = Icons.Outlined.Add)
            } else {
                FirstBookAdded(book, web, skipped, onOpen, onViewLibrary)
            }
        }
        if (book == null) {
            EmberSectionHeader(stringResource(StringRes.library_first_other_ways))
            EmberGroupCard {
                EmberSettingRow(
                    title = stringResource(StringRes.library_first_choose_file),
                    subtitle = null, icon = Icons.Outlined.Folder,
                    onClick = onChoose, trailing = { EmberChevron() },
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(if (linksWork) StringRes.add_books_paste_row else StringRes.books_add_paste),
                    subtitle = stringResource(StringRes.library_first_paste),
                    icon = Icons.Outlined.Link,
                    onClick = onPaste,
                    trailing = { EmberChevron() },
                )
            }
        }
    }
}

@Composable
private fun FirstBookAdded(book: BookUiModel, web: Boolean, skipped: Int, onOpen: () -> Unit, onViewLibrary: () -> Unit) {
    val openFocus = remember { FocusRequester() }
    if (web) LaunchedEffect(openFocus) { openFocus.requestFocus() }
    val cover: @Composable () -> Unit = {
        EmberCover(data = book.coverUrl, cacheKey = book.uuid, contentDescription = null, fallbackLabel = book.title,
            modifier = Modifier.size(width = 88.dp, height = 132.dp))
    }
    val details: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(StringRes.library_first_added), style = Ember.type.section, color = Ember.colors.accentText,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(book.title, style = Ember.type.screenTitle, color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
            val authors = book.authors.joinToString(", ")
            if (authors.isNotBlank()) Text(authors, style = Ember.type.meta, color = Ember.colors.ink2)
            Text(
                stringResource(if (web) StringRes.library_first_storage_browser else StringRes.library_first_storage_device),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
            )
            if (skipped > 0) Text(
                pluralStringResource(Res.plurals.library_first_skipped, skipped, skipped),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
            )
            EmberButton(stringResource(StringRes.library_first_open), onOpen, Modifier.focusRequester(openFocus))
            EmberButton(stringResource(StringRes.library_first_view_library), onViewLibrary, style = EmberButtonStyle.Text)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 250.dp * LocalDensity.current.fontScale) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                details(Modifier.weight(1f))
                cover()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cover()
                details(Modifier)
            }
        }
    }
}

@Composable
internal fun LibraryFirstBookImportDialog(
    fileNames: List<String>,
    web: Boolean,
    cloudAvailable: Boolean,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    bookCount: Int = fileNames.size,
) {
    EmberDialog(
        title = pluralStringResource(Res.plurals.library_first_confirm, bookCount),
        onDismissRequest = onDismiss,
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.general_back), onClick = onBack),
            EmberDialogAction(pluralStringResource(Res.plurals.library_first_add, bookCount), EmberDialogActionStyle.Main, onClick = onAdd),
        ),
        scrollBody = true,
    ) {
        fileNames.forEach { name ->
            Text(name, style = Ember.type.cardTitle, color = Ember.colors.ink)
        }
        EmberDialogBody(stringResource(if (web) StringRes.library_first_local_browser else StringRes.library_first_local_device))
        if (cloudAvailable) EmberDialogBody(stringResource(StringRes.library_first_cloud))
    }
}
