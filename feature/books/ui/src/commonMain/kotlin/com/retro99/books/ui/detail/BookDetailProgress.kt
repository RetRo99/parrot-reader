package com.retro99.books.ui.detail

import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.durationText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.sync.domain.ObservedTime
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.shelves_smart_state_finished
import resources.translations.book_detail_finished_on
import kotlin.time.Instant
import resources.translations.book_detail_chapter_progress
import resources.translations.book_detail_progress_announcement
import resources.translations.book_detail_percent
import resources.translations.book_detail_go_remote
import resources.translations.book_detail_use_remote
import resources.translations.book_detail_keep_local
import resources.translations.book_detail_time_left
import com.retro99.reader.domain.audio.audiobookTimeLeftMs
import resources.translations.book_detail_chapter_announcement
import resources.translations.book_detail_another_device
import resources.translations.book_detail_device_position
import resources.translations.book_detail_device_further

@Composable
internal fun BookDetailReadingSection(
    state: BookDetailViewState,
    dispatch: IntentDispatcher<BookDetailIntent>,
    actions: @Composable () -> Unit,
) {
    if (state.isFinished) {
        // In place of the percent and its bar: the book is done, wherever its last place was.
        Column {
            val date = state.finishedAtMillis?.let { at -> factDate(Instant.fromEpochMilliseconds(at).toString()) }
            Text(date?.let { stringResource(StringRes.book_detail_finished_on, it) }
                ?: stringResource(StringRes.shelves_smart_state_finished),
                style = Ember.type.meta.copy(fontWeight = FontWeight.Bold), color = Ember.colors.ink)
            Spacer(Modifier.height(20.dp))
            actions()
        }
        return
    }
    val progress = state.progressInfo
    if (progress == null) {
        actions()
        return
    }
    val fraction = progress.displayProgression ?: 0.0
    var behindHintDismissed by rememberSaveable(progress.bookUuid, progress.remoteProgression,
        progress.remoteObservedAt) { mutableStateOf(false) }
    val initialLocal = rememberSaveable(progress.bookUuid, progress.remoteProgression,
        progress.remoteObservedAt) { progress.localProgression ?: 0.0 }
    if (fraction <= 0 && !progress.hasConflict) {
        actions()
        return
    }
    val further = (progress.remoteProgression ?: 0.0) >
        (progress.localProgression ?: 0.0)
    val showBehindHint = progress.hasConflict && !further && !behindHintDismissed &&
        (progress.localProgression ?: 0.0) <= initialLocal
    Column {
        if (fraction > 0) {
            val chapter = progress.chapterIndex?.plus(1)
            val total = progress.totalChapters?.takeIf { count -> count > 0 }
            val label = if (chapter != null && total != null) stringResource(
                StringRes.book_detail_chapter_progress, progress.progressPercent, chapter, total,
            ) else stringResource(StringRes.book_detail_percent, progress.progressPercent)
            val announcement = if (chapter != null && total != null) stringResource(
                StringRes.book_detail_chapter_announcement, progress.progressPercent, chapter, total,
            ) else stringResource(
                StringRes.book_detail_progress_announcement, progress.progressPercent,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = Ember.type.meta.copy(fontWeight = FontWeight.Bold),
                    color = Ember.colors.ink, modifier = Modifier.weight(1f)
                        .semantics { contentDescription = announcement })
                val duration = bookPageDurationMs(progress.totalDurationMs, state.book?.audioDurationMs, state.fileLength?.audioDurationMs)
                val remaining = bookPageTimeLeftMs(duration, progress.bookTimeMs, fraction,
                    speed = if (state.book?.hasAudiobook == true) state.audiobookSpeed else 1f)
                if (remaining != null) {
                    Text(stringResource(StringRes.book_detail_time_left, durationText(remaining)),
                        style = Ember.type.meta, color = Ember.colors.ink2)
                }
            }
            Spacer(Modifier.height(8.dp))
            // The bar shows the story's share (licence left out); time left reads the raw place.
            DetailProgressBar((progress.shownProgression ?: 0.0).toFloat(), marker =
                progress.shownRemoteProgression?.toFloat()?.takeIf { showBehindHint })
        }
        if (progress.hasConflict) {
            val remote = progress.remoteProgressPercent ?: 0
            val device = progress.remoteDeviceName?.trim()?.takeIf { it.isNotEmpty() }
                ?: stringResource(StringRes.book_detail_another_device)
            val observed = progress.remoteObservedAt?.let { time ->
                ObservedTime.toEpochMillis(time)?.let { relativeTimeText(it) }
            }
            if (!further) {
                if (showBehindHint) {
                    Spacer(Modifier.height(10.dp))
                    val position = stringResource(StringRes.book_detail_device_position, device, remote)
                    val emphasis = SpanStyle(color = Ember.colors.ink, fontWeight = FontWeight.Bold)
                    val label = buildAnnotatedString {
                        append(position)
                        observed?.let { append(" · $it") }
                        val deviceStart = position.indexOf(device)
                        if (deviceStart >= 0) addStyle(emphasis, deviceStart, deviceStart + device.length)
                        val percent = "$remote%"
                        val percentStart = position.lastIndexOf(percent)
                        if (percentStart >= 0) addStyle(emphasis, percentStart, percentStart + percent.length)
                    }
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(
                            onClick = {}, onLongClick = { behindHintDismissed = true },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            label,
                            style = Ember.type.meta.copy(fontSize = 14.sp),
                            color = Ember.colors.ink2,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BehindPositionPill(
                            text = stringResource(StringRes.book_detail_use_remote, remote),
                            enabled = !state.isResolvingConflict,
                            onClick = { dispatch(BookDetailIntent.OnUseRemotePositionClicked) },
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.fillMaxWidth().background(Ember.colors.surface, shape)
                        .border(Ember.style.detailBorder, Ember.colors.line, shape).padding(14.dp),
                ) {
                    Text(stringResource(StringRes.book_detail_device_further, device, remote),
                        style = Ember.type.label, color = Ember.colors.ink)
                    observed?.let {
                        Text(it, style = Ember.type.meta,
                            color = Ember.colors.ink2)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailButton(
                            stringResource(StringRes.book_detail_go_remote, remote),
                            onClick = { dispatch(BookDetailIntent.OnUseRemotePositionClicked) },
                            enabled = !state.isResolvingConflict,
                            secondary = true,
                        )
                        EmberButton(
                            text = stringResource(StringRes.book_detail_keep_local),
                            onClick = { dispatch(BookDetailIntent.OnUseLocalPositionClicked) },
                            modifier = Modifier.weight(1f),
                            style = EmberButtonStyle.Text,
                            enabled = !state.isResolvingConflict,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(if (showBehindHint) 16.dp else 20.dp))
        actions()
    }
}

@Composable
private fun BehindPositionPill(text: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    // Keep the outline compact while making the entire 48dp-high area tappable.
    Box(
        Modifier.defaultMinSize(minWidth = 48.dp).height(48.dp).clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.height(36.dp)
                .border(if (Ember.style.isEink) 2.dp else 1.5.dp, Ember.colors.chipBorder, shape)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = Ember.colors.accentText,
                style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                maxLines = 1)
        }
    }
}

/** The book page's "about N left" for a book [durationMs] long, [bookTimeMs] (else [fraction]) in. */
internal fun bookPageTimeLeftMs(durationMs: Long?, bookTimeMs: Long?, fraction: Double, speed: Float): Long? =
    durationMs?.takeIf { millis -> millis > 0 }?.let { millis ->
        audiobookTimeLeftMs(millis, bookTimeMs ?: (millis * fraction).toLong(), speed)
    }

/**
 * The book's whole length for its page. [savedMs] is the player's length when the place was saved: for a
 * read-along that is the current chapter's overlay, so it changes with the place; only the narration's
 * length ([fileMs], from the file's overlays) is the book's.
 */
internal fun bookPageDurationMs(savedMs: Long?, bookMs: Long?, fileMs: Long?): Long? =
    fileMs ?: savedMs ?: bookMs
