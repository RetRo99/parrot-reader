package com.retro99.reader.ui.ask

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.announceOnWeb
import com.retro99.base.ui.compose.clipFill
import com.retro99.reader.domain.ask.AskError
import com.retro99.reader.domain.ask.isUnknownAnswer
import com.retro99.reader.domain.ask.withoutCitations
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

/** The two ways the words of a selection become a question: a name ("Who is Darcy?") or a passage ("What does it mean here?"). */
internal fun seedLooksLikeName(selection: String): Boolean {
    val words = selection.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return words.size in 1..3 && words.all { word -> word.first().isUpperCase() && word.none { it in ".!?;:,\"“”" } }
}

/** The string for what went wrong. */
internal fun askIssueText(issue: AskIssue): StringResource = when (issue) {
    AskIssue.BookText -> StringRes.ask_error_no_text
    is AskIssue.Service -> when (issue.failure.error) {
        AskError.NOT_CONFIGURED -> StringRes.ask_not_set_body
        AskError.UNAUTHORIZED -> StringRes.ask_error_unauthorized
        AskError.RATE_LIMITED -> StringRes.ask_error_rate
        AskError.NOT_FOUND -> StringRes.ask_error_not_found
        AskError.REFUSED -> StringRes.ask_error_refused
        AskError.TOO_LONG -> StringRes.ask_error_too_long
        AskError.SERVER -> StringRes.ask_error_server
        AskError.INSECURE -> StringRes.ask_problem_insecure
        AskError.TIMEOUT -> StringRes.ask_error_timeout
        AskError.NETWORK -> StringRes.ask_error_network
        AskError.BAD_RESPONSE -> StringRes.ask_error_bad
    }
}

/** Errors the reader can only fix in the setup, not by trying again. */
internal fun askIssueNeedsSetup(issue: AskIssue): Boolean =
    issue is AskIssue.Service && issue.failure.error in setOf(AskError.UNAUTHORIZED, AskError.NOT_FOUND, AskError.NOT_CONFIGURED, AskError.BAD_RESPONSE, AskError.NETWORK, AskError.INSECURE)

/** "Ask this book": the chat sheet. Shown while [state] is not null. */
@Composable
internal fun AskBookHost(state: AskUiState?, dispatch: (AskAction) -> Unit) {
    state ?: return
    val title = stringResource(StringRes.ask_title)
    val seed = state.seed
    val seeded = seed?.let {
        if (seedLooksLikeName(it)) stringResource(StringRes.ask_suggest_who, it.trim()) else stringResource(StringRes.ask_selection_passage, it.trim().take(160))
    }
    LaunchedEffect(seed) {
        if (seed != null && seeded != null) { dispatch(AskAction.InputChanged(seeded)); dispatch(AskAction.SeedUsed) }
    }
    EmberBottomSheet(onDismiss = { dispatch(AskAction.Close) }, modifier = Modifier.semantics { paneTitle = title }) {
        AskContent(state, dispatch, title)
    }
    if (state.settingsOpen) AskSettingsSheet(onDismiss = { dispatch(AskAction.CloseSettings) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AskContent(state: AskUiState, dispatch: (AskAction) -> Unit, title: String) {
    val colors = Ember.colors
    val scroll = rememberScrollState()
    val isEink = Ember.style.isEink
    val last = state.messages.lastOrNull()
    val finishedAnswer = last?.takeUnless { it.streaming }
    val citationCount = finishedAnswer?.sources?.size ?: 0
    val showsTruncation = finishedAnswer?.truncated == true
    // Sample the old range before the completion rows are added to the layout.
    val followCompletion = remember(last?.id, citationCount, showsTruncation) {
        (citationCount == 0 && !showsTruncation) || scroll.maxValue == Int.MAX_VALUE || !scroll.canScrollForward
    }
    // The newest words stay in view while an answer is written.
    LaunchedEffect(state.messages.size, last?.text?.length, citationCount, showsTruncation, state.issue, isEink) {
        if (!followCompletion) return@LaunchedEffect
        // Wait for the answer and any cited passages to be measured.
        withFrameNanos {}
        val bottom = snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE }
        if (isEink) scroll.scrollTo(bottom) else scroll.animateScrollTo(bottom)
    }
    Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("✦", color = colors.accentText, modifier = Modifier.padding(end = 10.dp).noSessionReplay().clearAndSetSemantics {})
            Text(title, style = Ember.type.screenTitle, color = colors.ink, modifier = Modifier.weight(1f).semantics { heading() })
        }
        // Under the title, not beside it: beside it the title broke inside a word on a narrow phone at a larger font size.
        if (state.messages.isNotEmpty() || state.configured) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (state.messages.isNotEmpty()) EmberButton(stringResource(StringRes.ask_new_chat), { dispatch(AskAction.StartOver) }, style = EmberButtonStyle.Text, compact = true, enabled = !state.busy)
            // The service can always be changed from here (a wrong address, a new key).
            if (state.configured) EmberButton(stringResource(StringRes.ask_setup), { dispatch(AskAction.OpenSettings) }, style = EmberButtonStyle.Text, compact = true)
        }
        Text(stringResource(StringRes.ask_subtitle), color = colors.ink2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 10.dp))
        Column(
            Modifier.noSessionReplay().fillMaxWidth().heightIn(max = 440.dp).weight(1f, fill = false).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val host = state.host
            when {
                !state.configured -> EmberMessageBox(
                    message = state.keyAddress?.let { stringResource(StringRes.ask_problem_key_unreadable_for, it) }
                        ?: stringResource(if (state.keyUnreadable) StringRes.ask_problem_key_unreadable else StringRes.ask_not_set_body), title = stringResource(StringRes.ask_not_set_title),
                ) { EmberButton(stringResource(StringRes.ask_setup), { dispatch(AskAction.OpenSettings) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
                !state.noticeAccepted -> EmberMessageBox(
                    message = stringResource(StringRes.ask_note, host.orEmpty()), title = stringResource(StringRes.ask_note_title),
                ) {
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EmberButton(stringResource(StringRes.ask_note_accept), { dispatch(AskAction.AcceptNotice) }, compact = true)
                        EmberButton(stringResource(StringRes.ask_setup), { dispatch(AskAction.OpenSettings) }, style = EmberButtonStyle.Outline, compact = true)
                    }
                }
            }
            state.messages.forEach { message -> AskMessage(message, state.phase, dispatch) }
            state.issue?.let { issue ->
                EmberMessageBox(message = stringResource(askIssueText(issue)), isError = true) {
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (issue != AskIssue.BookText) EmberButton(stringResource(StringRes.ask_retry), { dispatch(AskAction.Retry) }, compact = true)
                        if (askIssueNeedsSetup(issue)) EmberButton(stringResource(StringRes.ask_setup), { dispatch(AskAction.OpenSettings) }, style = EmberButtonStyle.Outline, compact = true)
                    }
                }
            }
            if (state.messages.isEmpty() && state.configured && state.noticeAccepted) Suggestions(state, dispatch)
        }
        // No question box until a service is set and its notice accepted: Set up is the one next step (QA-BUG-2305).
        if (askInputShown(state)) AskInput(state, dispatch)
    }
}

/** The question box shows only when asking can work: a service is set and its notice accepted. */
internal fun askInputShown(state: AskUiState): Boolean = state.configured && state.noticeAccepted

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Suggestions(state: AskUiState, dispatch: (AskAction) -> Unit) {
    val lastChapter = stringResource(StringRes.ask_suggest_last_chapter)
    val remind = stringResource(StringRes.ask_suggest_remind)
    val remindPrefill = stringResource(StringRes.ask_prefill_remind)
    val whoBlank = stringResource(StringRes.ask_suggest_who_blank)
    val whoPrefill = stringResource(StringRes.ask_prefill_who)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        state.names.forEach { name ->
            val question = stringResource(StringRes.ask_suggest_who, name)
            EmberChip(question, selected = false, role = Role.Button, onClick = { dispatch(AskAction.Send(question)) })
        }
        if (state.names.isEmpty()) EmberChip(whoBlank, selected = false, role = Role.Button, onClick = { dispatch(AskAction.InputChanged(whoPrefill)) })
        EmberChip(lastChapter, selected = false, role = Role.Button, onClick = { dispatch(AskAction.Send(lastChapter)) })
        EmberChip(remind, selected = false, role = Role.Button, onClick = { dispatch(AskAction.InputChanged(remindPrefill)) })
    }
}

@Composable
private fun AskMessage(message: AskMessageUi, phase: AskPhase, dispatch: (AskAction) -> Unit) {
    val colors = Ember.colors
    if (message.fromReader) {
        val description = stringResource(StringRes.ask_question_label, message.text)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                Modifier.widthIn(max = 320.dp).clipFill(colors.navActive, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp)
                    .semantics { contentDescription = description },
            ) { Text(message.text, color = readableOnNavActive(colors, colors.ink), fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.noSessionReplay().clearAndSetSemantics {}) }
        }
        return
    }
    if (message.text.isBlank()) {
        // Waiting for the first words: a status line, read out once.
        val status = stringResource(if (phase == AskPhase.Preparing) StringRes.ask_preparing else StringRes.ask_writing)
        Text(status, color = colors.ink2, fontSize = 14.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        return
    }
    val shown = withoutCitations(message.text)
    val unknown = !message.streaming && isUnknownAnswer(message.text)
    val label = stringResource(StringRes.ask_answer_label, shown)
    // While words arrive the screen reader is not told each one; the finished answer is read once.
    val finished = if (message.streaming) Modifier.noSessionReplay().clearAndSetSemantics {} else Modifier.semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }
    LaunchedEffect(message.streaming) { if (!message.streaming) announceOnWeb(shown) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().clipFill(colors.bg, RoundedCornerShape(18.dp))
                .border(1.dp, colors.line, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp).then(finished),
        ) {
            Text(shown, color = if (unknown) colors.ink2 else colors.ink, fontSize = 15.sp, lineHeight = 22.sp,
                fontWeight = if (unknown) FontWeight.Medium else FontWeight.Normal)
        }
        if (message.streaming) {
            Text(stringResource(StringRes.ask_writing), color = colors.ink2, fontSize = 13.sp)
        }
        if (message.truncated && !message.streaming) {
            Text(stringResource(StringRes.ask_answer_truncated), color = colors.ink2, fontSize = 13.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (message.sources.isNotEmpty() && !message.streaming) {
            Text(stringResource(StringRes.ask_passages_used), color = colors.ink2, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            message.sources.forEach { source -> SourceRow(source, dispatch) }
        }
    }
}

@Composable
private fun SourceRow(source: AskSourceUi, dispatch: (AskAction) -> Unit) {
    val colors = Ember.colors
    val where = source.title ?: stringResource(StringRes.ask_passage_untitled)
    val snippet = source.excerpt.replace(Regex("\\s+"), " ").trim()
    val description = stringResource(StringRes.ask_passage_description, where, snippet.take(120))
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clipFill(colors.surface, RoundedCornerShape(14.dp))
            .border(1.dp, colors.line, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button) { dispatch(AskAction.Jump(source)) }
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(where, color = colors.accentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(snippet, color = colors.ink, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AskInput(state: AskUiState, dispatch: (AskAction) -> Unit) {
    val ready = state.configured && state.noticeAccepted
    val send = stringResource(StringRes.ask_send)
    val stop = stringResource(StringRes.ask_stop)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EmberTextField(
            value = state.input,
            onValueChange = { dispatch(AskAction.InputChanged(it)) },
            label = stringResource(StringRes.ask_input_hint),
            modifier = Modifier.weight(1f),
            enabled = ready && !state.busy,
            singleLine = false,
            maxLines = 4,
        )
        val canSend = ready && !state.busy && state.input.isNotBlank()
        val action = state.busy || canSend
        Box(
            Modifier.size(52.dp)
                .clipFill(if (action) Ember.colors.accent else Ember.colors.track, RoundedCornerShape(26.dp))
                .clickable(enabled = action, role = Role.Button, onClickLabel = if (state.busy) stop else send) {
                    dispatch(if (state.busy) AskAction.Stop else AskAction.Send())
                }
                .semantics { contentDescription = if (state.busy) stop else send },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (state.busy) Icons.Filled.Stop else Icons.AutoMirrored.Filled.Send, null, tint = if (action) Ember.colors.onAccent else Ember.colors.ink2)
        }
    }
}
