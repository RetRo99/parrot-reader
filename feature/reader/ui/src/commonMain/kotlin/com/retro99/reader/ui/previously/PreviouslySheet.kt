package com.retro99.reader.ui.previously

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.reader.ui.recap.RecapProse
import com.retro99.reader.ui.reader.ReaderIntent
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

/**
 * "Previously...": the card the reader built for this return, plus the AI recap when the user has one.
 * Same sheet as the reader's "Last time" recap; Listen reads it in the chosen read-aloud voice.
 */
@Composable
internal fun ReaderPreviouslyHost(
    card: PreviouslyCard?,
    speaking: Boolean,
    dispatch: com.retro99.base.ui.IntentDispatcher<ReaderIntent>,
) {
    card ?: return
    val summary = card.summary
    val title = stringResource(StringRes.reader_previously_title)
    val ago = pluralStringResource(PluralRes.reader_previously_ago, card.daysAway, card.daysAway)
    val chapter = card.chapterTitle?.let { stringResource(StringRes.reader_previously_chapter, it) }
    val lastRead = stringResource(StringRes.reader_previously_last_read)
    val names = card.names.takeIf { it.isNotEmpty() }
        ?.let { stringResource(StringRes.reader_previously_names, it.joinToString(", ")) }
    val progress = card.percent?.let { percent ->
        card.minutesLeft?.let { stringResource(StringRes.reader_previously_progress_left, percent, it) }
            ?: stringResource(StringRes.reader_previously_progress, percent)
    }
    val spoken = previouslySpokenText(listOfNotNull(title, chapter, summary, card.passage.takeIf { it.isNotBlank() }?.let { "$lastRead. $it" }, names, progress))
    val close = { dispatch(ReaderIntent.PreviouslyClose) }
    EmberBottomSheet(onDismiss = close, modifier = Modifier.semantics { paneTitle = "$title $ago" }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("✦", color = Ember.colors.accentText, modifier = Modifier.padding(end = 12.dp).noSessionReplay().clearAndSetSemantics {})
                Text(title, style = Ember.type.screenTitle, color = Ember.colors.ink, modifier = Modifier.weight(1f).semantics { heading() })
            }
            Text(listOfNotNull(ago, chapter).joinToString(" · "), color = Ember.colors.ink2, fontSize = 13.sp)
            summary?.let {
                RecapProse(it)
                Text(stringResource(StringRes.recap_ai_notice), color = Ember.colors.ink2, fontSize = 13.sp)
            }
            if (card.passage.isNotBlank()) {
                Text(lastRead, color = Ember.colors.ink2, fontSize = 13.sp, modifier = Modifier.semantics { heading() })
                Text(card.passage, color = Ember.colors.ink, fontSize = 16.sp)
            }
            names?.let { Text(it, color = Ember.colors.ink, fontSize = 14.sp) }
            progress?.let { Text(it, color = Ember.colors.ink2, fontSize = 14.sp) }
            val listenLabel = stringResource(if (speaking) StringRes.reader_previously_stop else StringRes.reader_previously_listen)
            val listenDescription = stringResource(if (speaking) StringRes.reader_previously_stop_description else StringRes.reader_previously_listen_description)
            EmberButton(
                listenLabel,
                onClick = { dispatch(if (speaking) ReaderIntent.PreviouslyStop else ReaderIntent.PreviouslyListen(spoken)) },
                style = EmberButtonStyle.Outline,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = listenDescription },
            )
            EmberButton(stringResource(StringRes.recap_continue), onClick = close, modifier = Modifier.fillMaxWidth())
            if (summary == null) Text(stringResource(StringRes.reader_previously_note), color = Ember.colors.ink2, fontSize = 13.sp)
        }
    }
}

/** Lines joined so the voice pauses between them. */
internal fun previouslySpokenText(lines: List<String>): String =
    lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") { if (it.last() in ".!?…") it else "$it." }
