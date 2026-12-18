package com.retro99.home.ui.navigation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import com.retro99.base.ui.replay.noSessionReplay
import resources.translations.continue_reading_resume
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.CoilImage
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogFocus
import com.retro99.base.progressPercentOf
import com.retro99.books.domain.BookFinish
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.translations.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import resources.translations.continue_reading_line_description
import resources.translations.continue_reading_resume_action
import org.jetbrains.compose.resources.stringResource
import resources.translations.clear_current_book_body
import resources.translations.clear_current_book_title
import resources.translations.continue_reading_clear
import resources.translations.continue_reading_title
import resources.translations.general_cancel
import com.retro99.base.ui.compose.clipFill

/**
 * Size of the floating bubble in dp.
 */
private val BUBBLE_SIZE = 56.dp

/**
 * A circular floating bubble that shows the currently reading book cover.
 * Designed to be used with [DraggableFloatingBubble] for drag-to-pin functionality.
 * Tapping it navigates directly to the reader.
 */
@Composable
fun ContinueReadingBubble(
    currentlyReading: CurrentlyReadingUiModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .size(BUBBLE_SIZE)
            .shadow(
                elevation = 8.dp,
                shape = CircleShape,
            )
            .clip(CircleShape)
            .clickable(
                onClickLabel = stringResource(StringRes.continue_reading_title),
                role = Role.Button,
                onClick = onClick,
            ),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(
            contentAlignment = Alignment.Center,
        ) {
            if (currentlyReading.coverUrl != null) {
                // Show book cover filling the bubble
                CoilImage(
                    data = currentlyReading.coverUrl,
                    cacheKey = "continue_reading_bubble_${currentlyReading.bookUuid}",
                    contentDescription = currentlyReading.bookTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(BUBBLE_SIZE)
                        .clip(CircleShape),
                )
            } else {
                // Fallback to book icon
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = currentlyReading.bookTitle,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

/** The card's bar and percent: the story's share ([BookFinish.storyProgression]) of the library's progress, else Continue's own. */
internal fun continueProgression(progressInfo: BookProgressInfoUiModel?, currentlyReading: CurrentlyReadingUiModel): Double =
    BookFinish.storyProgression(
        progressInfo?.displayProgression ?: currentlyReading.totalProgression,
        progressInfo?.length ?: currentlyReading.length,
    ) ?: 0.0

/**
 * Ember "Continue reading" hero card: cover, title, author, progress and a Resume button.
 * A long press clears the shortcut, after the same confirmation Settings uses.
 *
 * @param progressInfo The book's progress as the library list holds it. The card shows that
 * same value, so it can never disagree with the book's row; the snapshot taken while reading
 * ([CurrentlyReadingUiModel.totalProgression]) is only a fallback for a book the library
 * hasn't loaded yet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueReadingShelf(
    currentlyReading: CurrentlyReadingUiModel,
    author: String?,
    progressInfo: BookProgressInfoUiModel?,
    onClick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    val type = Ember.type
    val cardShape = RoundedCornerShape(18.dp)
    val cardBorder = if (style.progressOutlined) {
        Modifier.border(2.dp, colors.line, cardShape)
    } else {
        Modifier
    }
    var showClearConfirmation by remember { mutableStateOf(false) }
    val progression = continueProgression(progressInfo, currentlyReading)
    val progressPercent = progressPercentOf(progression)

    Box(
        modifier = modifier
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .fillMaxWidth()
            .then(cardBorder)
            .clipFill(colors.surface, cardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClickLabel = stringResource(StringRes.continue_reading_clear),
                    onLongClick = { showClearConfirmation = true },
                )
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EmberCover(
                data = currentlyReading.coverUrl,
                cacheKey = "continue_reading_shelf_${currentlyReading.bookUuid}",
                contentDescription = null, // the title is read from the text beside it
                fallbackLabel = currentlyReading.bookTitle,
                elevation = style.coverElevation,
                modifier = Modifier.size(width = 96.dp, height = 144.dp),
            )

            // heightIn: the cover's height at normal font sizes, taller when large fonts need it
            Column(modifier = Modifier.weight(1f).heightIn(min = 144.dp)) {
                Text(
                    text = stringResource(StringRes.continue_reading_title).uppercase(),
                    style = type.eyebrow,
                    color = colors.accentText,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = currentlyReading.bookTitle,
                    style = type.cardTitle,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!author.isNullOrBlank()) {
                    Text(
                        text = author,
                        style = type.author,
                        color = colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EmberProgress(
                        progress = progression.toFloat(),
                        height = style.progressHeight,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "$progressPercent%",
                        style = type.label,
                        color = colors.ink2,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                EmberButton(
                    text = stringResource(StringRes.continue_reading_resume),
                    onClick = onClick,
                    icon = Icons.Default.PlayArrow,
                    compact = true,
                )
            }
        }
    }

    if (showClearConfirmation) ClearCurrentBookDialog({ showClearConfirmation = false }, onClear)
}

/** Compact's Continue card (64x96 cover, eyebrow, title, author, progress, play), the same taps as [ContinueReadingShelf]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueReadingLine(
    currentlyReading: CurrentlyReadingUiModel,
    author: String?,
    progressInfo: BookProgressInfoUiModel?,
    onClick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val type = Ember.type
    val shape = RoundedCornerShape(18.dp)
    var showClearConfirmation by remember { mutableStateOf(false) }
    val percent = progressPercentOf(continueProgression(progressInfo, currentlyReading))
    val description = stringResource(StringRes.continue_reading_line_description, currentlyReading.bookTitle, percent)
    val resume = stringResource(StringRes.continue_reading_resume_action)
    val clearLabel = stringResource(StringRes.continue_reading_clear)
    Row(
        modifier = modifier
            .padding(start = 24.dp, end = 24.dp, bottom = 10.dp)
            .fillMaxWidth()
            .heightIn(min = 124.dp)
            .border(if (Ember.style.progressOutlined) 2.dp else 1.dp, colors.line, shape)
            .clipFill(colors.surface, shape)
            .combinedClickable(onClick = onClick, onLongClickLabel = clearLabel, onLongClick = { showClearConfirmation = true })
            .semantics { contentDescription = description }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        EmberCover(
            data = currentlyReading.coverUrl,
            cacheKey = "continue_reading_shelf_${currentlyReading.bookUuid}",
            contentDescription = null,
            fallbackLabel = currentlyReading.bookTitle,
            modifier = Modifier.size(width = 64.dp, height = 96.dp),
        )
        Column(Modifier.weight(1f).noSessionReplay().clearAndSetSemantics {}) {
            Text(text = stringResource(StringRes.continue_reading_title).uppercase(), style = type.eyebrow, color = colors.accentText, maxLines = 1)
            Text(text = currentlyReading.bookTitle, style = type.bookTitle, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!author.isNullOrBlank()) {
                Text(text = author, style = type.meta, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                EmberProgress(
                    progress = continueProgression(progressInfo, currentlyReading).toFloat(),
                    height = Ember.style.progressHeight,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(text = "$percent%", style = type.meta, color = colors.ink2, maxLines = 1)
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clipFill(colors.accent, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = resume },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.onAccent)
        }
    }
    if (showClearConfirmation) ClearCurrentBookDialog({ showClearConfirmation = false }, onClear)
}

@Composable
internal fun ClearCurrentBookDialog(onDismiss: () -> Unit, onClear: () -> Unit, focus: EmberDialogFocus? = null) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.clear_current_book_title),
        focus = focus,
        body = AnnotatedString(stringResource(StringRes.clear_current_book_body)),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.continue_reading_clear),
                style = EmberDialogActionStyle.Destructive,
                onClick = {
                    onDismiss()
                    onClear()
                },
            ),
        ),
    )
}

