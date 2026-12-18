package com.retro99.statistics.ui

import com.retro99.base.ui.replay.noSessionReplay
import org.jetbrains.compose.resources.StringResource
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.books.domain.BookFinish
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.*
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.reader.ui.recap.RecapProse
import com.retro99.reader.ui.recap.RecapSettingsSheet
import resources.translations.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.stringTextWrapper
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.recap.RecapRequestResult
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.statistics_recap_retry_unavailable
import resources.translations.statistics_recap_request_failed
import resources.translations.statistics_recap_text_unavailable
import resources.translations.statistics_recap_sign_in
import resources.translations.statistics_session_detail_back
import resources.translations.statistics_session_detail_time
import resources.translations.statistics_session_detail_title
import com.retro99.base.ui.compose.dayAndTimeText

/** A session's statistics and its stored recap, inside the sessions sheet. */
@Composable
internal fun SessionDetailContent(
    detail: SessionDetailState,
    onBack: () -> Unit,
    onGenerateRecap: () -> Unit,
    modifier: Modifier = Modifier,
    onSignIn: () -> Unit = {},
) {
    val session = detail.session
    var recapSettingsOpen by remember { mutableStateOf(false) }
    if (recapSettingsOpen) RecapSettingsSheet(onDismiss = { recapSettingsOpen = false })
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val backLabel = stringResource(StringRes.statistics_session_detail_back)
            EmberTooltip(backLabel) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = backLabel,
                    )
                }
            }
            Text(
                text = stringResource(StringRes.statistics_session_detail_title),
                style = Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
                color = Ember.colors.ink,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(
            text = session.bookTitle,
            style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
            color = Ember.colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = "${dayAndTimeText(session.startTime, withTime = false)}, " +
                stringResource(
                    StringRes.statistics_session_detail_time,
                    session.startTimeFormatted,
                    session.endTimeFormatted,
                ) + (detail.recapChapterTitle?.let { " · $it" } ?: ""),
            style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp),
            color = Ember.colors.ink2,
            // The line ends with the chapter the session stopped in: the book's own words.
            modifier = Modifier.noSessionReplay().padding(bottom = 16.dp),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SessionStatTile(
                stringResource(StringRes.recap_time_read),
                stringTextWrapper(session.durationFormatted),
                Modifier.weight(1f),
                spokenValue = spokenReadingTime(session.durationMs),
            )
            session.pagesRead?.let { pages ->
                SessionStatTile(stringResource(StringRes.recap_pages_read), pages.toString(), Modifier.weight(1f))
            }
            session.endProgression?.let { end ->
                SessionStatTile(stringResource(StringRes.recap_ended_at), "${BookFinish.shownPercent(end, detail.length)}%", Modifier.weight(1f))
            }
        }

        if (!detail.recapsAvailable) return@Column
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 16.dp),
            color = Ember.colors.line,
        )

        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = Ember.colors.accentText)) { append("✦ ") }
                append(stringResource(StringRes.recap_section_title).removePrefix("✦ "))
            },
            style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
            color = Ember.colors.ink,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        SessionRecapSection(detail = detail)
        RecapGenerateAction(detail = detail, onGenerate = onGenerateRecap)
        when (detail.recap) {
            SessionRecapUiState.SignInRequired -> EmberButton(text = stringResource(StringRes.recap_sign_in), onClick = onSignIn, style = EmberButtonStyle.Text)
            SessionRecapUiState.WaitingForOptIn -> EmberButton(text = stringResource(StringRes.recap_turn_on_action), onClick = { recapSettingsOpen = true }, style = EmberButtonStyle.Text)
            else -> Unit
        }
    }
}

@Composable
private fun SessionStatTile(label: String, value: String, modifier: Modifier, spokenValue: String? = null) {
    // One TalkBack stop per tile: the value, then its label.
    EmberGroupCard(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = value,
                modifier = if (spokenValue != null) Modifier.semantics { contentDescription = spokenValue } else Modifier,
                style = Ember.type.meta.copy(fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
                color = Ember.colors.ink,
            )
            Text(label, fontSize = 13.sp, color = Ember.colors.ink2)
        }
    }
}

@Composable
private fun SessionRecapSection(
    detail: SessionDetailState,
) {
    when (val recap = if (detail.recapRequestResult in setOf(RecapRequestResult.QUEUED, RecapRequestResult.IN_PROGRESS))
        SessionRecapUiState.Generating else detail.recap) {
        SessionRecapUiState.Loading -> RecapMessage(stringResource(StringRes.recap_writing))
        SessionRecapUiState.Ready -> RecapMessage(stringResource(StringRes.recap_none))
        is SessionRecapUiState.None -> {
            RecapMessage(stringResource(StringRes.recap_none))
            // Audiobooks never capture recaps; the other lines would mislead.
            if (detail.session.bookType != BookType.AUDIOBOOK) {
                RecapMessage(stringResource(StringRes.statistics_recap_text_unavailable))
            }
        }
        SessionRecapUiState.Ineligible -> RecapMessage(stringResource(StringRes.recap_too_short))
        SessionRecapUiState.WaitingForOptIn ->
            RecapMessage(stringResource(StringRes.recap_turned_off))
        SessionRecapUiState.Generating -> RecapMessage(stringResource(StringRes.recap_writing))
        is SessionRecapUiState.Succeeded -> {
            RecapProse(recap.summary)
            Text(
                text = stringResource(StringRes.recap_ai_notice),
                style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = Ember.colors.ink2,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        SessionRecapUiState.NotEnough -> RecapMessage(stringResource(StringRes.recap_too_short))
        is SessionRecapUiState.FailedRetryable -> {
            RecapMessage(stringResource(StringRes.recap_failed))
        }
        is SessionRecapUiState.FailedPermanent -> {
            RecapMessage(stringResource(StringRes.recap_failed))
            if (!recap.canRetry) RecapMessage(stringResource(StringRes.statistics_recap_retry_unavailable))
        }
        SessionRecapUiState.SignInRequired -> RecapMessage(stringResource(StringRes.recap_signed_out))
        SessionRecapUiState.Offline -> RecapMessage(stringResource(StringRes.recap_offline))
        SessionRecapUiState.Limited -> RecapMessage(stringResource(StringRes.recap_limit))
        SessionRecapUiState.Expired -> RecapMessage(stringResource(StringRes.recap_expired))
        SessionRecapUiState.Suspended -> RecapMessage(stringResource(recapSuspendedMessage(LocalCloudBookStorageEnabled.current)))
    }
}

@Composable
private fun RecapGenerateAction(
    detail: SessionDetailState,
    onGenerate: () -> Unit,
) {
    when (detail.recapRequestResult) {
        RecapRequestResult.QUEUED, RecapRequestResult.IN_PROGRESS, RecapRequestResult.ALREADY_GENERATED -> Unit
        RecapRequestResult.TEXT_UNAVAILABLE -> RecapMessage(stringResource(StringRes.statistics_recap_retry_unavailable))
        RecapRequestResult.ACCOUNT_REQUIRED -> RecapMessage(stringResource(StringRes.statistics_recap_sign_in))
        null -> Unit
    }
    if (detail.recapRequestFailed) RecapMessage(stringResource(StringRes.statistics_recap_request_failed))
    if (!detail.canRequestRecap) return
    EmberButton(
        text = stringResource(if (detail.recap == SessionRecapUiState.Ready) StringRes.recap_write else StringRes.recap_retry),
        onClick = onGenerate,
        style = EmberButtonStyle.Soft,
        compact = true,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun RecapMessage(text: String) {
    Text(
        text = text,
        style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp),
        color = Ember.colors.ink2,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** A suspended account's recap line: Parrot Cloud's books are named only when it holds books. */
internal fun recapSuspendedMessage(bookStorageEnabled: Boolean): StringResource =
    if (bookStorageEnabled) StringRes.parrot_cloud_account_suspended else StringRes.parrot_cloud_account_suspended_sync_only
