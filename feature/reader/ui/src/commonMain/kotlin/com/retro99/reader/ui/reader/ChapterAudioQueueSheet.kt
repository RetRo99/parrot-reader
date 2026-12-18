package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.audiobook_chapter_number
import resources.translations.general_cancel
import resources.translations.general_close
import resources.translations.reader_tts_queue_a11y_clear
import resources.translations.reader_tts_queue_a11y_remove
import resources.translations.reader_tts_queue_a11y_row
import resources.translations.reader_tts_queue_a11y_status_now
import resources.translations.reader_tts_queue_a11y_status_waiting
import resources.translations.reader_tts_queue_a11y_status_waits_for_charging
import resources.translations.reader_tts_queue_a11y_stop
import resources.translations.reader_tts_queue_clear
import resources.translations.reader_tts_queue_clear_prompt
import resources.translations.reader_tts_queue_clear_message
import resources.translations.reader_tts_queue_clear_title
import resources.translations.reader_tts_queue_empty_sub
import resources.translations.reader_tts_queue_empty_title
import resources.translations.reader_tts_queue_a11y_status_paused
import resources.translations.reader_tts_queue_now
import resources.translations.reader_tts_queue_stop
import resources.translations.reader_tts_queue_title
import resources.translations.reader_tts_queue_up_next
import resources.translations.reader_tts_queue_while_charging
import com.retro99.base.ui.compose.clipFill
import com.retro99.reader.domain.align.romanNumeralValue

internal data class ChapterAudioQueueActions(
    val onDismiss: () -> Unit,
    /**
     * Stops the chapter being prepared now; what it has already done is kept. An automatic
     * chapter is also skipped by later automatic picks, as the × of a waiting one is.
     */
    val onStop: (String) -> Unit = {},
    /** Takes a waiting chapter out of the queue. */
    val onRemove: (String) -> Unit = {},
    val onClear: () -> Unit = {},
)

/**
 * The "Chapter audio" sheet of the `prep-queue` board. What it says is
 * [chapterAudioQueueUi]'s; this draws it.
 */
@Composable
internal fun ChapterAudioQueueSheet(
    ui: ChapterAudioQueueUi,
    isEink: Boolean,
    actions: ChapterAudioQueueActions,
    /** Inside the sheet, because a modal sheet covers the screen's own snackbars. */
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val colors = Ember.colors
    val scope = rememberCoroutineScope()
    var confirmingClear by remember { mutableStateOf(false) }
    val clearLabel = stringResource(StringRes.reader_tts_queue_a11y_clear)
    ReaderSheet(docked = false, onDismiss = actions.onDismiss, footer = null) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(maxHeight * if (sheetIsShort(maxHeight.value)) 1f else 0.68f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        stringResource(StringRes.reader_tts_queue_title),
                        style = Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 32.sp),
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    LocalReaderPanelPin.current?.invoke()
                    IconButton(onClick = actions.onDismiss, modifier = Modifier.offset(x = 12.dp).size(48.dp)) { // glyph on the line
                        Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink)
                    }
                }
                Text(
                    stringResource(ui.intro, *ui.introArgs.toTypedArray()),
                    color = colors.ink2,
                    fontSize = 15.sp,
                )
                Spacer(Modifier.height(20.dp))

                if (ui.isEmpty) {
                    EmptyQueue()
                    return@Column
                }

                ui.now?.let { now ->
                    Eyebrow(stringResource(StringRes.reader_tts_queue_now))
                    Spacer(Modifier.height(10.dp))
                    val stopped = now.stoppedMessage?.let { message -> stringResource(message) }
                    NowCard(now, isEink, onStop = {
                        actions.onStop(now.jobId)
                        stopped?.let { message -> scope.launch { snackbarHostState.showSnackbar(message) } }
                    })
                    Spacer(Modifier.height(20.dp))
                }
                if (ui.upNext.isNotEmpty()) {
                    Eyebrow(stringResource(StringRes.reader_tts_queue_up_next))
                    Spacer(Modifier.height(10.dp))
                    QueueCard(isEink) {
                        ui.upNext.forEachIndexed { index, row ->
                            if (index > 0) Divider()
                            UpNextRow(row, onRemove = { actions.onRemove(row.jobId) })
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                if (ui.whileCharging.isNotEmpty()) {
                    Eyebrow(stringResource(StringRes.reader_tts_queue_while_charging))
                    Spacer(Modifier.height(10.dp))
                    QueueCard(isEink) {
                        ui.whileCharging.forEachIndexed { index, row ->
                            if (index > 0) Divider()
                            val held = row.held
                            if (held != null) HeldRow(row, held) else UpNextRow(row, onRemove = { actions.onRemove(row.jobId) })
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                // Clearing scheduled work asks for confirmation.
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { confirmingClear = true }
                            .padding(horizontal = 12.dp)
                            .semantics { contentDescription = clearLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(StringRes.reader_tts_queue_clear_prompt),
                            color = if (isEink) colors.ink else colors.destructive,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            FontSizeUndoSnackbarHost(
                snackbarHostState,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
            )
        }
    }

    if (confirmingClear) {
        ClearDialog(
            onDismiss = { confirmingClear = false },
            onConfirm = {
                confirmingClear = false
                actions.onClear()
            },
        )
    }
}

@Composable
private fun EmptyQueue() {
    val colors = Ember.colors
    Column {
        Text(
            stringResource(StringRes.reader_tts_queue_empty_title),
            color = colors.ink,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(StringRes.reader_tts_queue_empty_sub),
            color = colors.ink2,
            fontSize = 14.sp,
        )
    }
}

/** 11sp bold caps with the design system's tracking; `accentText`, black on e-ink. */
@Composable
private fun Eyebrow(text: String) {
    Text(
        text.uppercase(),
        color = if (Ember.style.isEink) Ember.colors.ink else Ember.colors.accentText,
        fontSize = if (Ember.style.isEink) 13.sp else 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp,
    )
}

@Composable
private fun QueueCard(isEink: Boolean, content: @Composable () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clipFill(colors.surface, shape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier),
    ) {
        content()
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ember.colors.line))
}

@Composable
internal fun chapterDisplayTitle(title: String?): String {
    val plainTitle = title.orEmpty().trim()
    val number = plainTitle.toIntOrNull()?.takeIf { it > 0 } ?: romanNumeralValue(plainTitle)
    return if (number == null) title.orEmpty() else stringResource(StringRes.audiobook_chapter_number, number)
}

@Composable
private fun NowCard(now: ChapterAudioQueueNow, isEink: Boolean, onStop: () -> Unit) {
    val colors = Ember.colors
    val chapter = chapterDisplayTitle(now.chapterTitle)
    val stopLabel = stringResource(StringRes.reader_tts_queue_a11y_stop, chapter)
    QueueCard(isEink) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pausedLabel = if (now.isPaused) {
                    listOfNotNull(
                        chapter,
                        now.bookTitle?.takeIf { title -> title.isNotEmpty() },
                        stringResource(StringRes.reader_tts_queue_a11y_status_paused),
                    ).joinToString(", ")
                } else {
                    null
                }
                Column(
                    Modifier.weight(1f).then(
                        if (pausedLabel != null) {
                            Modifier.clearAndSetSemantics { contentDescription = pausedLabel }
                        } else {
                            Modifier
                        },
                    ),
                ) {
                    Text(
                        chapter,
                        color = colors.ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    now.sub?.let { sub ->
                        Text(
                            stringResource(sub, *now.subArgs.toTypedArray()),
                            color = colors.ink2,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.size(12.dp))
                // The designer's answer 5: an automatic chapter gets the same Stop as one asked
                // for by hand; × is for waiting rows only.
                // The name goes on the button itself, so it is one stop that says which chapter (RA-20).
                EmberButton(
                    text = stringResource(StringRes.reader_tts_queue_stop),
                    onClick = onStop,
                    modifier = Modifier.semantics { contentDescription = stopLabel },
                    style = EmberButtonStyle.Outline,
                    compact = true,
                )
            }
            Spacer(Modifier.height(12.dp))
            if (now.isPaused && !isEink) {
                MutedProgressBar(now.progress)
            } else {
                PackProgressBar(fraction = now.progress, isEink = isEink)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(now.note, *now.noteArgs.toTypedArray()),
                color = colors.ink2,
                fontSize = 14.sp,
            )
            now.pausedNote?.let { note ->
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(note, *now.pausedNoteArgs.toTypedArray()),
                    color = colors.ink2,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun UpNextRow(row: ChapterAudioQueueRow, onRemove: () -> Unit) {
    val colors = Ember.colors
    val chapter = chapterDisplayTitle(row.chapterTitle)
    // The design's "queue rows read '<chapter>, <book>, <status>'".
    val description = stringResource(
        StringRes.reader_tts_queue_a11y_row,
        chapter,
        row.bookTitle.orEmpty(),
        stringResource(
            if (row.waitsForCharging) StringRes.reader_tts_queue_a11y_status_waits_for_charging
            else StringRes.reader_tts_queue_a11y_status_waiting,
        ),
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 12.dp)
                .semantics { contentDescription = description },
        ) {
            Text(
                chapter,
                color = colors.ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            row.sub?.let { sub ->
                Text(
                    stringResource(sub, *row.subArgs.toTypedArray()),
                    color = colors.ink2,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                Icons.Default.Close,
                stringResource(StringRes.reader_tts_queue_a11y_remove, chapter),
                tint = colors.ink2,
            )
        }
    }
}

/**
 * A chapter another of the person's devices is preparing: the cloud-sync icon where a waiting
 * row has its ×, and nothing to tap or swipe, since removing it here would not stop that device.
 */
@Composable
private fun HeldRow(row: ChapterAudioQueueRow, held: ChapterAudioQueueHeld) {
    val colors = Ember.colors
    val chapter = chapterDisplayTitle(row.chapterTitle)
    val status = stringResource(held.a11yStatus, *held.a11yStatusArgs.resolved().toTypedArray())
    val description = stringResource(StringRes.reader_tts_queue_a11y_row, chapter, row.bookTitle.orEmpty(), status)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(start = 16.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(
                chapter,
                color = colors.ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            row.sub?.let { sub ->
                Text(
                    stringResource(sub, *row.subArgs.resolved().toTypedArray()),
                    color = colors.ink2,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Same 48dp slot as the ×, so held and waiting rows line up; decorative, the label says it.
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(held.icon, contentDescription = null, tint = colors.ink2)
        }
    }
}

/** A device word arrives as a [StringResource] and is written out before formatting. */
@Composable
private fun List<Any>.resolved(): List<Any> = map { arg -> if (arg is StringResource) stringResource(arg) else arg }

@Composable
private fun ClearDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.reader_tts_queue_clear_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.reader_tts_queue_clear),
                style = EmberDialogActionStyle.Destructive,
                onClick = onConfirm,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
        ),
        content = {
            Text(
                stringResource(StringRes.reader_tts_queue_clear_message),
                color = Ember.colors.ink2,
                fontSize = 14.sp,
            )
        },
    )
}
