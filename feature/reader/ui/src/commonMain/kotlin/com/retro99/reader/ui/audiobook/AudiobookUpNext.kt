package com.retro99.reader.ui.audiobook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.audiobook_clear_queue_action
import resources.translations.audiobook_clear_queue_title
import resources.translations.audiobook_move_down
import resources.translations.audiobook_move_up
import resources.translations.book_detail_audiobook
import resources.translations.general_cancel
import resources.translations.queue_clear
import resources.translations.queue_download_mobile_data
import resources.translations.queue_dropped_notice
import resources.translations.queue_empty
import resources.translations.queue_note_getting_ready
import resources.translations.queue_note_mobile_data
import resources.translations.queue_note_timed_out
import resources.translations.queue_remove_book
import resources.translations.queue_up_next
import resources.translations.queue_up_next_count
import resources.translations.shelves_done
import resources.translations.shelves_reorder_position

/**
 * "Up next · 2"; opens the queue sheet. Sits under the track header on the player. [dropped]: the
 * title of a book that could not be played and was taken off, said until the sheet is opened.
 */
@Composable
internal fun UpNextHeader(count: Int, dropped: String?, onClick: () -> Unit) {
    val label = if (count > 0) stringResource(StringRes.queue_up_next_count, count) else stringResource(StringRes.queue_up_next)
    val droppedNote = dropped?.let { stringResource(StringRes.queue_dropped_notice, it.ifBlank { stringResource(StringRes.book_detail_audiobook) }) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            droppedNote?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The Up next queue has Move up, Move down and Remove buttons for each book.
 * Every change is saved at once; Done closes.
 */
@Composable
internal fun UpNextSheet(
    queue: List<QueueRowModel>,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (QueuedAudiobook) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onAllowMobileData: (QueuedAudiobook) -> Unit = {},
) {
    var confirmClear by remember { mutableStateOf(false) }
    val rowHeight = 72.dp
    // Read inside the gesture, which outlives a recomposition.
    val current by rememberUpdatedQueue(queue)
    // TalkBack says where a book went; a screen reader hears a change in a live region, not a moved row.
    var lastMoved by remember { mutableStateOf<QueuedAudiobook?>(null) }
    fun move(entry: QueuedAudiobook, by: Int): Boolean {
        val from = current.indexOfFirst { it.entry == entry }
        val to = from + by
        if (from < 0 || to !in current.indices) return false
        onMove(from, to)
        lastMoved = entry
        return true
    }
    val fallbackName = stringResource(StringRes.book_detail_audiobook)
    AudiobookSheet(
        onDismiss = onDismiss,
        footer = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (queue.isNotEmpty()) EmberButton(
                    text = stringResource(StringRes.audiobook_clear_queue_action),
                    onClick = { confirmClear = true },
                    style = EmberButtonStyle.Outline,
                    modifier = Modifier.weight(1f),
                )
                EmberButton(stringResource(StringRes.shelves_done), onDismiss, Modifier.weight(1f), EmberButtonStyle.Text)
            }
        },
    ) {
        AudiobookSheetHeading(
            stringResource(StringRes.queue_up_next),
            Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp),
        )
        if (queue.isEmpty()) {
            Text(
                text = stringResource(StringRes.queue_empty),
                style = Ember.type.meta,
                color = Ember.colors.ink2,
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp),
            )
        }
        lastMoved?.let { moved ->
            val place = current.indexOfFirst { it.entry == moved }
            if (place >= 0) {
                val name = current[place].title.ifBlank { fallbackName }
                Text(
                    text = stringResource(StringRes.shelves_reorder_position, name, place + 1, current.size),
                    modifier = Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    maxLines = 1,
                )
            }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            current.forEachIndexed { index, row ->
                key(row.entry) {
                    val name = row.title.ifBlank { fallbackName }
                    val position = stringResource(StringRes.shelves_reorder_position, name, index + 1, current.size)
                    val removeLabel = stringResource(StringRes.queue_remove_book, name)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = rowHeight),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.clearAndSetSemantics { contentDescription = position },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("${index + 1}", style = Ember.type.meta, color = Ember.colors.ink2, modifier = Modifier.width(20.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(name, style = Ember.type.bookTitle, color = Ember.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    row.author?.let {
                                        Text(it, style = Ember.type.author, color = Ember.colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            row.note?.let { note ->
                                // Outside the row's one spoken line, so TalkBack reads the note and finds the button.
                                Text(
                                    text = stringResource(
                                        when (note) {
                                            QueueRowNote.GettingReady -> StringRes.queue_note_getting_ready
                                            QueueRowNote.NeedsMobileData -> StringRes.queue_note_mobile_data
                                            QueueRowNote.TimedOut -> StringRes.queue_note_timed_out
                                        },
                                    ),
                                    style = Ember.type.meta,
                                    color = Ember.colors.ink2,
                                    modifier = Modifier.padding(start = 32.dp),
                                )
                                if (note == QueueRowNote.NeedsMobileData) {
                                    Text(
                                        text = stringResource(StringRes.queue_download_mobile_data),
                                        style = Ember.type.meta,
                                        color = Ember.colors.ink,
                                        modifier = Modifier.padding(start = 32.dp).clickable(role = Role.Button) { onAllowMobileData(row.entry) }.padding(vertical = 8.dp),
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { onRemove(row.entry) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = removeLabel, tint = Ember.colors.ink2)
                        }
                        IconButton(onClick = { move(row.entry, -1) }, enabled = index > 0, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, stringResource(StringRes.audiobook_move_up, name))
                        }
                        IconButton(onClick = { move(row.entry, 1) }, enabled = index < current.lastIndex, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, stringResource(StringRes.audiobook_move_down, name))
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AudiobookClearQueueDialog(
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                onClear()
            },
        )
    }
}

@Composable
internal fun AudiobookClearQueueDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.audiobook_clear_queue_title),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.queue_clear), EmberDialogActionStyle.Destructive, onClick = onConfirm),
        ),
    )
}

@Composable
private fun rememberUpdatedQueue(queue: List<QueueRowModel>) =
    androidx.compose.runtime.rememberUpdatedState(queue)
