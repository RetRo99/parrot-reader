package com.retro99.catalogue.ui.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.catalogue.ui.downloads.catalogueAnnouncementSender
import com.retro99.server.api.ServerHeader
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

/** Whether a Custom headers sheet holds changes: the list differs from what it opened with, or a name or value is typed (D10). */
internal fun headersSheetFilled(opened: List<ServerHeader>, list: List<ServerHeader>, name: String, value: String): Boolean =
    list != opened || name.isNotBlank() || value.isNotBlank()

/** Whether a single-value sheet (an address) differs from the saved value once trimmed. */
internal fun textSheetFilled(opened: String?, typed: String): Boolean = typed.trim() != opened.orEmpty().trim()

/** The question that guards typed input: Keep editing (first, focused) or Discard. Back, Escape and a tap outside mean Keep editing. */
@Composable
internal fun DiscardPrompt(title: String, body: String, onKeep: () -> Unit, onDiscard: () -> Unit) {
    EmberDialog(
        onDismissRequest = onKeep,
        title = title,
        body = AnnotatedString(body),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.edit_details_keep_editing), initialFocus = true, onClick = onKeep),
            EmberDialogAction(stringResource(StringRes.edit_details_discard), EmberDialogActionStyle.Destructive, onClick = onDiscard),
        ),
    )
}

/**
 * The dismiss of an edit sheet: with [filled] input it asks "Discard your changes?" first, and Discard says so once and then
 * dismisses (D10). [onDiscarded] runs before the dismiss so the host can send focus back to the row that opened the sheet.
 * A sheet that saves calls its own plain dismiss, never this one.
 */
@Composable
internal fun rememberGuardedDismiss(filled: Boolean, onDiscarded: () -> Unit = {}, onDismiss: () -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    val announce = catalogueAnnouncementSender()
    val done = stringResource(StringRes.catalogue_discard_sheet_done)
    if (asking) {
        DiscardPrompt(
            title = stringResource(StringRes.edit_details_discard_title),
            body = stringResource(StringRes.catalogue_discard_sheet_body),
            onKeep = { asking = false },
            onDiscard = { asking = false; announce(done); onDiscarded(); onDismiss() },
        )
    }
    return { if (filled) asking = true else onDismiss() }
}
