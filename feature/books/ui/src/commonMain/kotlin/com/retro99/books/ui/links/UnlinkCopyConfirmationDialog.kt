package com.retro99.books.ui.links

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.translations.StringRes
import resources.translations.link_unlink
import resources.translations.link_unlink_ask_title
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_cancel
import resources.translations.link_not_same_book
import resources.translations.link_unlink_confirm_message
import resources.translations.link_unlink_confirm_title
import resources.translations.book_detail_unlink_never

@Composable
fun UnlinkCopyConfirmationDialog(
    copy: LinkedCopyUiModel,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** Plain Unlink: it may be suggested again, so no "never suggest" line. */
    plain: Boolean = false,
) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(if (plain) StringRes.link_unlink_ask_title else StringRes.link_unlink_confirm_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
            EmberDialogAction(
                label = stringResource(if (plain) StringRes.link_unlink else StringRes.link_not_same_book),
                style = EmberDialogActionStyle.Main,
                onClick = onConfirm,
            ),
        ),
        modifier = modifier,
        body = AnnotatedString(
            stringResource(
                StringRes.link_unlink_confirm_message,
                copy.title,
                copy.home.label(),
            ) + if (plain) "" else "\n\n" + stringResource(StringRes.book_detail_unlink_never),
        ),
    )
}
