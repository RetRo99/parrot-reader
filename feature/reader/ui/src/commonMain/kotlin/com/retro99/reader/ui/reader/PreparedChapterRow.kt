package com.retro99.reader.ui.reader

import com.retro99.base.formatByteSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_cancel
import resources.translations.reader_tts_prepared_chapter_a11y_progress
import resources.translations.reader_tts_prepared_chapter_a11y_ready
import resources.translations.reader_tts_prepared_chapter_delete_confirm
import resources.translations.reader_tts_prepared_chapter_delete_message
import resources.translations.reader_tts_prepared_chapter_delete_everywhere
import resources.translations.reader_tts_prepared_chapter_delete_message_cloud
import resources.translations.reader_tts_prepared_chapter_delete_message_in_cloud
import resources.translations.reader_tts_prepared_dropbox_delete_message
import resources.translations.reader_tts_prepared_chapter_delete_this_phone
import resources.translations.reader_tts_prepared_chapter_delete_title
import resources.translations.reader_tts_prepared_cloud_download
import resources.translations.reader_tts_prepared_cloud_manage_storage
import resources.translations.reader_tts_prepared_cloud_settings
import resources.translations.reader_tts_prepared_cloud_turn_on
import com.retro99.base.ui.compose.clipFill

/** What the row's buttons can ask for. */
internal data class PreparedChapterActions(
    val onPrepare: () -> Unit,
    val onContinue: () -> Unit = onPrepare,
    /** Join the queue, where the row would once have refused. */
    val onAddChapterToQueue: () -> Unit = {},
    /** Take this chapter out of the queue. */
    val onRemoveChapterFromQueue: () -> Unit = {},
    /** Open the "Chapter audio" sheet. */
    val onSeeChapterAudioQueue: () -> Unit = {},
    val onCancel: () -> Unit,
    /** Deletes this chapter's audio here and, where there is one, its copy in Parrot Cloud. */
    val onDelete: () -> Unit,
    /** Deletes only this phone's copy; Parrot Cloud keeps its own for other devices. */
    val onDeleteFromThisPhone: () -> Unit = {},
    val onOpenVoices: () -> Unit,
    /** Puts the voice, rate and pitch back to the ones the audio was saved with. */
    val onReadLive: () -> Unit = {},
    val onUsePrepared: () -> Unit = {},
    val onPrepareRest: () -> Unit = {},
    /** RA-35: move this book's preparation to the selected voice. */
    val onPrepareInChosenVoice: () -> Unit = {},
    /** Asks for the notification permission through read-aloud's existing flow. */
    val onAllowNotifications: () -> Unit = {},
    /** Fetch a chapter another device prepared. Only ever on request. */
    val onDownload: () -> Unit = {},
    /**
     * To the cloud account screen, which shows the allowance and its
     * breakdown. **This is also where a "get more storage" action will be
     * attached when paid storage is built**: see
     * `CloudAccountScreen.kt`'s `GetMoreStorageSlot`.
     */
    val onManageStorage: () -> Unit = {},
    /** "Turn on" on the backup line: the existing upload-consent flow. */
    val onTurnOnUploads: () -> Unit = {},
    /** "Settings" on the backup line: the Parrot Cloud screen. */
    val onOpenCloudSettings: () -> Unit = {},
)

/**
 * The chapter-audio row, which lives *inside* the voice card under a divider (design
 * decision 1): it belongs to the voice, because it is prepared with that voice, rate and
 * pitch. What it says and offers is decided by [preparedChapterRowUi], so every state is
 * covered by a test; this only draws it.
 *
 * The slow variant tints the row, which the boards measure as `navActive` at
 * [SLOW_TINT_ALPHA] over the card. The card's own accent outline is the voice card's job,
 * from the same [PreparedChapterRowUi.isSlow].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreparedChapterRow(
    state: PreparedChapterRowState,
    inputs: PreparedChapterRowInputs,
    isEink: Boolean,
    actions: PreparedChapterActions,
    modifier: Modifier = Modifier,
    cloud: PreparedChapterCloudInputs = PreparedChapterCloudInputs(),
) {
    val colors = Ember.colors
    val bookStorage = LocalCloudBookStorageEnabled.current
    val progressRow = preparedChapterCloudProgressRow(cloud, bookStorage)
    val ui = progressRow ?: preparedChapterRowUi(state, inputs)
    // The owner's decision: one cloud line, and only where the row is settled.
    val cloudUi = if (progressRow == null && ui.showsCloudLine) preparedChapterCloudUi(cloud, bookStorage) else null
    val title = stringResource(ui.title, *ui.titleArgs.toTypedArray())
    val sub = stringResource(ui.sub, *ui.subArgs.toTypedArray())
    var confirmingDelete by remember { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxWidth()
            .background(if (ui.isSlow) colors.navActive.copy(alpha = SLOW_TINT_ALPHA) else Color.Transparent)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = ui.icon.vector(),
                contentDescription = null,
                tint = if (ui.icon == PreparedChapterIcon.PAUSE) colors.ink2 else when (ui.titleTone) {
                    PreparedChapterTitleTone.SUCCESS -> if (isEink) colors.ink else colors.success
                    PreparedChapterTitleTone.ERROR -> if (isEink) colors.ink else colors.error
                    PreparedChapterTitleTone.NORMAL -> if (isEink) colors.ink else colors.accentText
                },
                modifier = Modifier.size(20.dp).padding(top = 1.dp),
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(
                    title,
                    color = when (ui.titleTone) {
                        PreparedChapterTitleTone.SUCCESS -> if (isEink) colors.ink else colors.success
                        PreparedChapterTitleTone.ERROR -> if (isEink) colors.ink else colors.error
                        PreparedChapterTitleTone.NORMAL -> colors.ink
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(sub, color = colors.ink2, fontSize = 13.sp)
                ui.progress?.let { fraction ->
                    Spacer(Modifier.height(8.dp))
                    if (ui.isProgressMuted && !isEink) {
                        MutedProgressBar(fraction)
                    } else {
                        PackProgressBar(fraction = fraction, isEink = isEink)
                    }
                    Spacer(Modifier.height(4.dp))
                }
                ui.progressNote?.let { note ->
                    Text(
                        stringResource(note, *ui.progressNoteArgs.toTypedArray()),
                        color = colors.ink2,
                        fontSize = 13.sp,
                        // No live region here: TalkBack treats an empty description as absent and
                        // would read this note at every sentence (RA-25). Progress is spoken at
                        // quarters by ProgressAnnouncement below.
                    )
                }
                ProgressAnnouncement(state)
                // One line of status under the sub text, never a second card.
                cloudUi?.let { line ->
                    Spacer(Modifier.height(4.dp))
                    CloudLine(line, isEink, actions)
                }
                if (ui.buttons.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ui.buttons.forEachIndexed { index, button ->
                            RowButton(
                                button = button,
                                leading = index == 0,
                                onClick = {
                                    if (button.action == PreparedChapterAction.DELETE) confirmingDelete = true
                                    else actions.invoke(button.action)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmingDelete) {
        when (preparedChapterDeleteDialog(cloud, LocalCloudBookStorageEnabled.current)) {
            PreparedChapterDeleteDialog.SINGLE -> DeleteDialog(
                state = state,
                cloud = cloud,
                onDismiss = { confirmingDelete = false },
                onConfirm = {
                    confirmingDelete = false
                    actions.onDelete()
                },
            )
            PreparedChapterDeleteDialog.THIS_PHONE_OR_EVERYWHERE -> DeleteWhereDialog(
                onDismiss = { confirmingDelete = false },
                onThisPhone = {
                    confirmingDelete = false
                    actions.onDeleteFromThisPhone()
                },
                onEverywhere = {
                    confirmingDelete = false
                    actions.onDelete()
                },
            )
        }
    }
}

/** The design's accessibility rule: progress spoken at 25 % steps, and once on finish. */
@Composable
private fun ProgressAnnouncement(state: PreparedChapterRowState) {
    val announcement = preparedChapterAnnouncement(state) ?: return
    val text = when (announcement) {
        is PreparedChapterAnnouncement.Progress ->
            stringResource(StringRes.reader_tts_prepared_chapter_a11y_progress, announcement.percent)
        PreparedChapterAnnouncement.Ready -> stringResource(StringRes.reader_tts_prepared_chapter_a11y_ready)
    }
    // An empty box that only carries a description: the words are already on screen, and
    // reading them twice is worse than not reading them at all. 1 dp: Android leaves a box with
    // no size out of what TalkBack is told.
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = text
        },
    )
}

@Composable
private fun CloudLine(
    line: PreparedChapterCloudUi,
    isEink: Boolean,
    actions: PreparedChapterActions,
) {
    val colors = Ember.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(line.status, *line.statusArgs.toTypedArray()),
            // Storage full is the one cloud state that is an error, so it is the one in
            // the error colour (the owner's decision).
            color = if (line.isError && !isEink) colors.error else colors.ink2,
            fontSize = 13.sp,
            // The status wraps and the button keeps its width. Without this the longest
            // line ("In Parrot Cloud, made for other settings · 4.4 MB") squeezed Download
            // to eight pixels on the Samsung — a button nobody could press.
            modifier = Modifier.weight(1f, fill = false),
        )
        line.action?.let { action ->
            Spacer(Modifier.size(8.dp))
            EmberButton(
                text = stringResource(action.cloudLabel()),
                onClick = { actions.invoke(action) },
                style = EmberButtonStyle.Text,
            )
        }
    }
}

@Composable
private fun RowButton(button: PreparedChapterButton, onClick: () -> Unit, leading: Boolean = false) {
    val label = stringResource(button.label, *button.labelArgs.toTypedArray())
    val description = button.description?.let { res ->
        stringResource(res, *button.descriptionArgs.toTypedArray())
    }
    val semantics = if (description == null) Modifier else Modifier.semantics {
        contentDescription = description
    }
    when (button.style) {
        // Tonal, not filled: Play is the only filled button on the sheet (decision 2).
        PreparedChapterButtonStyle.TONAL ->
            EmberButton(label, onClick, semantics, style = EmberButtonStyle.Soft, compact = true)
        PreparedChapterButtonStyle.OUTLINED -> EmberButton(
            text = label,
            onClick = onClick,
            style = EmberButtonStyle.Outline,
            enabled = button.isEnabled,
            compact = true,
            destructive = button.isDestructive,
        )
        // A leading text button's label, not its 12 padding, starts on the row's line.
        PreparedChapterButtonStyle.TEXT -> EmberButton(
            label,
            onClick,
            if (leading) semantics.offset(x = (-12).dp) else semantics,
            style = EmberButtonStyle.Text,
        )
    }
}

@Composable
private fun DeleteDialog(
    state: PreparedChapterRowState,
    cloud: PreparedChapterCloudInputs,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val bytes = preparedChapterDeleteBytes(state)
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.reader_tts_prepared_chapter_delete_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.reader_tts_prepared_chapter_delete_confirm),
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
                stringResource(
                    if (preparedChapterDeleteRemovesCloudCopy(cloud, LocalCloudBookStorageEnabled.current)) {
                        StringRes.reader_tts_prepared_chapter_delete_message_cloud
                    } else {
                        StringRes.reader_tts_prepared_chapter_delete_message
                    },
                    formatByteSize(bytes),
                ),
                color = Ember.colors.ink2,
                fontSize = 14.sp,
            )
            if (preparedChapterDeleteLeavesDropboxCopy(cloud)) {
                Text(
                    stringResource(StringRes.reader_tts_prepared_dropbox_delete_message),
                    color = Ember.colors.ink2,
                    fontSize = 14.sp,
                )
            }
        },
    )
}

/**
 * The designer's answer 8, when Parrot Cloud has a copy: the safe choice is the filled
 * button, deleting everywhere is the destructive text button, then Cancel.
 */
@Composable
private fun DeleteWhereDialog(onDismiss: () -> Unit, onThisPhone: () -> Unit, onEverywhere: () -> Unit) {
    val colors = Ember.colors
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.reader_tts_prepared_chapter_delete_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.reader_tts_prepared_chapter_delete_everywhere),
                style = EmberDialogActionStyle.Destructive,
                onClick = onEverywhere,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
        ),
        content = {
            Text(
                stringResource(StringRes.reader_tts_prepared_chapter_delete_message_in_cloud),
                color = colors.ink2,
                fontSize = 14.sp,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clipFill(colors.accent, CircleShape)
                    .clickable(role = Role.Button, onClick = onThisPhone)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(StringRes.reader_tts_prepared_chapter_delete_this_phone),
                    color = colors.onAccent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
    )
}

@Composable
private fun PreparedChapterIcon.vector(): ImageVector = when (this) {
    PreparedChapterIcon.DOWNLOAD -> Icons.Outlined.FileDownload
    PreparedChapterIcon.CLOCK -> Icons.Default.Schedule
    PreparedChapterIcon.HEADPHONES -> Icons.Default.Headphones
    PreparedChapterIcon.WARNING -> Icons.Default.WarningAmber
    PreparedChapterIcon.ERROR -> Icons.Default.ErrorOutline
    PreparedChapterIcon.PAUSE -> Icons.Default.Pause
}

/** D2's paused bar: [PackProgressBar]'s shape with `muted-accent` fill, since nothing is moving. */
@Composable
internal fun MutedProgressBar(fraction: Float) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clipFill(colors.track, shape)
            .progressSemantics(fraction.coerceIn(0f, 1f)),
    ) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(6.dp).background(colors.mutedAccent))
    }
}

/** Parrot Cloud's two actions keep the labels the cloud run gave them. */
private fun PreparedChapterAction.cloudLabel(): StringResource = when (this) {
    PreparedChapterAction.MANAGE_STORAGE -> StringRes.reader_tts_prepared_cloud_manage_storage
    PreparedChapterAction.TURN_ON_UPLOADS -> StringRes.reader_tts_prepared_cloud_turn_on
    PreparedChapterAction.OPEN_CLOUD_SETTINGS -> StringRes.reader_tts_prepared_cloud_settings
    else -> StringRes.reader_tts_prepared_cloud_download
}

private fun PreparedChapterActions.invoke(action: PreparedChapterAction) = when (action) {
    PreparedChapterAction.PREPARE,
    PreparedChapterAction.PREPARE_AGAIN,
    PreparedChapterAction.RETRY,
    -> onPrepare()
    PreparedChapterAction.CONTINUE -> onContinue()
    PreparedChapterAction.READ_LIVE -> onReadLive()
    PreparedChapterAction.USE_PREPARED -> onUsePrepared()
    PreparedChapterAction.PREPARE_REST -> onPrepareRest()
    PreparedChapterAction.PREPARE_IN_CHOSEN_VOICE -> onPrepareInChosenVoice()
    PreparedChapterAction.CANCEL, PreparedChapterAction.STOP_OTHER_CHAPTER -> onCancel()
    PreparedChapterAction.ADD_TO_QUEUE -> onAddChapterToQueue()
    PreparedChapterAction.REMOVE_FROM_QUEUE -> onRemoveChapterFromQueue()
    PreparedChapterAction.SEE_QUEUE -> onSeeChapterAudioQueue()
    PreparedChapterAction.DELETE -> onDelete()
    PreparedChapterAction.DOWNLOAD_VOICE, PreparedChapterAction.REVIEW_TERMS -> onOpenVoices()
    PreparedChapterAction.ALLOW_NOTIFICATIONS -> onAllowNotifications()
    PreparedChapterAction.DOWNLOAD -> onDownload()
    PreparedChapterAction.MANAGE_STORAGE -> onManageStorage()
    PreparedChapterAction.TURN_ON_UPLOADS -> onTurnOnUploads()
    PreparedChapterAction.OPEN_CLOUD_SETTINGS -> onOpenCloudSettings()
}

/** Measured from the boards: `navActive` at this alpha over the card's own surface. */
internal const val SLOW_TINT_ALPHA = 0.35f
