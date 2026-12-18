package com.retro99.books.ui.links

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_cancel
import resources.translations.link_confirm_action
import resources.translations.link_confirm_body
import resources.translations.link_confirm_copy
import resources.translations.link_confirm_linking
import resources.translations.link_confirm_title
import resources.translations.positions_format_audio
import resources.translations.positions_format_ebook
import resources.translations.positions_format_readalong

@Composable
internal fun LinkConfirmationSheet(
    first: BookUiModel,
    second: BookUiModel,
    isLinking: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    EmberBottomSheet(onDismiss = { if (!isLinking) onDismiss() }) {
        LinkConfirmationBody(first, second, isLinking, error, onDismiss, onConfirm)
    }
}

/** The sheet's content, apart from its window so a test can measure it. */
@Composable
internal fun LinkConfirmationBody(
    first: BookUiModel,
    second: BookUiModel,
    isLinking: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    // Scrolls: on a landscape phone or with the IME up the two buttons must stay reachable.
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(StringRes.link_confirm_title), style = Ember.type.screenTitle, color = Ember.colors.ink)
        listOf(first, second).forEach { book ->
            EmberCard {
                Text(book.title, style = Ember.type.meta, color = Ember.colors.ink)
                // Title and author match by design; the format and where it is tell the two apart.
                Text(stringResource(StringRes.link_confirm_copy, book.formatLabel(), book.home.label()),
                    style = Ember.type.meta, color = Ember.colors.ink2)
            }
        }
        Text(stringResource(StringRes.link_confirm_body), style = Ember.type.meta, color = Ember.colors.ink2)
        error?.let { Text(it, style = Ember.type.meta, color = Ember.colors.error) }
        EmberButton(
            text = stringResource(if (isLinking) StringRes.link_confirm_linking else StringRes.link_confirm_action),
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isLinking,
        )
        EmberButton(
            text = stringResource(StringRes.general_cancel),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            style = EmberButtonStyle.Text,
            enabled = !isLinking,
        )
    }
}

/** The same format words as the Positions cards. */
@Composable
private fun BookUiModel.formatLabel(): String = stringResource(when {
    hasReadaloud -> StringRes.positions_format_readalong
    hasAudiobook && !hasEbook -> StringRes.positions_format_audio
    else -> StringRes.positions_format_ebook
})
