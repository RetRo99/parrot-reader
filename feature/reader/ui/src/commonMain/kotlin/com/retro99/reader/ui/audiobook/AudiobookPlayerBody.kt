package com.retro99.reader.ui.audiobook

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.retro99.reader.domain.audio.audiobookTimeLeftMs
import com.retro99.reader.ui.reader.KeepScreenOn
import com.retro99.reader.ui.reader.PositionConflictDialog
import com.retro99.reader.ui.reader.PositionSettleBar
import com.retro99.reader.ui.reader.SleepTimerEndingPrompt
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_audiobook
import resources.translations.audiobook_missing_files
import resources.translations.audiobook_download_unavailable
import resources.translations.audiobook_stream_unavailable
import resources.translations.audiobook_playback_failed
import com.retro99.base.formatClockTime

/** The audiobook player screen, below each platform's back handling. */
@Composable
internal fun AudiobookPlayerBody(viewModel: AudiobookPlayerViewModel, onOpenBookDetails: (() -> Unit)? = null) {
    val state by viewModel.viewState.collectAsState()

    KeepScreenOn(enabled = state.isPlaying)

    val audioPlayerState = AudioPlayerState(
        bookUuid = state.bookUuid,
        bookTitle = state.bookTitle,
        bookCoverUrl = state.bookCoverUrl,
        bookAuthor = state.bookAuthor,
        autoplayBlocked = state.autoplayBlocked,
        missingFiles = state.error == AudiobookProblem.MissingFiles,
        bookProgressPercent = bookProgressPercent(state),

        isPlaying = state.isPlaying,
        isBuffering = state.isBuffering,
        isLoading = state.isLoading,
        currentPositionMs = state.currentPositionMs,
        totalDurationMs = state.totalDurationMs,
        currentTrackIndex = state.currentTrackIndex,
        trackCount = state.trackCount,
        trackTitles = state.trackTitles,
        trackLengthsMs = state.trackDurationsMs?.takeIf { lengths -> lengths.size == state.trackCount }.orEmpty(),
        playbackSpeed = state.playbackSpeed,
        bookTimeLeftMs = audiobookTimeLeftMs(
            state.trackDurationsMs?.takeIf { lengths -> lengths.size == state.trackCount },
            state.currentTrackIndex,
            state.currentPositionMs,
            state.playbackSpeed,
        ),
        error = when (state.error) {
            AudiobookProblem.MissingFiles -> stringResource(StringRes.audiobook_missing_files)
            AudiobookProblem.DownloadUnavailable -> stringResource(StringRes.audiobook_download_unavailable)
            AudiobookProblem.StreamUnavailable -> stringResource(StringRes.audiobook_stream_unavailable)
            AudiobookProblem.Playback -> stringResource(StringRes.audiobook_playback_failed, formatClockTime(state.currentPositionMs))
            null -> null
        },
        sleepRemainingMs = state.sleepRemainingMs,
        sleepFading = state.sleepFading,
        sleepEndAnnouncement = state.sleepEndAnnouncement,
        sleepChosenMs = state.sleepChosenMs,
        sleepCustomMinutes = state.sleepCustomMinutes,
        queue = state.queue,
        queueDropped = state.queueDropped,
        audioExtras = state.audioExtras,
        canSkipSilence = state.canSkipSilence,
        canBoostVolume = state.canBoostVolume,
    ).byChapter(
        activeChapterTimeline(state.chapters, state.trackDurationsMs, state.trackCount, state.currentTrackIndex, state.currentPositionMs),
    )

    val callbacks = AudioPlayerCallbacks(
        onPlayPause = { viewModel.onIntent(AudiobookPlayerIntent.PlayPauseClicked) },
        onSkipForward = { viewModel.onIntent(AudiobookPlayerIntent.SkipForwardClicked) },
        onSkipBackward = { viewModel.onIntent(AudiobookPlayerIntent.SkipBackwardClicked) },
        onPreviousTrack = { viewModel.onIntent(AudiobookPlayerIntent.PreviousTrackClicked) },
        onNextTrack = { viewModel.onIntent(AudiobookPlayerIntent.NextTrackClicked) },
        onSeek = { positionMs -> viewModel.onIntent(AudiobookPlayerIntent.SeekTo(positionMs)) },
        onSeekInChapter = { chapter, positionMs -> viewModel.onIntent(AudiobookPlayerIntent.SeekInChapter(chapter, positionMs)) },
        onSelectTrack = { trackIndex -> viewModel.onIntent(AudiobookPlayerIntent.SelectTrack(trackIndex)) },
        onSpeedChange = { speed -> viewModel.onIntent(AudiobookPlayerIntent.PlaybackSpeedChanged(speed)) },
        onClose = { viewModel.close() },
        onRetry = { viewModel.onIntent(AudiobookPlayerIntent.Retry) },
        onStartSleepTimer = { durationMs -> viewModel.onIntent(AudiobookPlayerIntent.StartSleepTimer(durationMs)) },
        onCustomSleepTimer = { minutes -> viewModel.onIntent(AudiobookPlayerIntent.StartCustomSleepTimer(minutes)) },
        onExtendSleepTimer = { viewModel.onIntent(AudiobookPlayerIntent.ExtendSleepTimer) },
        onCancelSleepTimer = { viewModel.onIntent(AudiobookPlayerIntent.CancelSleepTimer) },
        onQueueMove = { from, to -> viewModel.onIntent(AudiobookPlayerIntent.QueueMove(from, to)) },
        onQueueRemove = { book -> viewModel.onIntent(AudiobookPlayerIntent.QueueRemove(book)) },
        onQueueClear = { viewModel.onIntent(AudiobookPlayerIntent.QueueClear) },
        onQueueAllowMobileData = { book -> viewModel.onIntent(AudiobookPlayerIntent.QueueAllowMobileData(book)) },
        onQueueNoticeSeen = { viewModel.onIntent(AudiobookPlayerIntent.QueueNoticeSeen) },
        onMissingFiles = { if (onOpenBookDetails == null) viewModel.close() else viewModel.close(onOpenBookDetails) },
        onAudioExtrasChange = { extras -> viewModel.onIntent(AudiobookPlayerIntent.AudioExtrasChanged(extras)) },
    )

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            AudioPlayerScreen(
                state = audioPlayerState,
                callbacks = callbacks,
                titleFallback = stringResource(StringRes.book_detail_audiobook),
                onBack = { viewModel.close() },
            )
        }
        state.prompt.settleBar?.let { bar ->
            PositionSettleBar(
                model = bar,
                onSettle = { viewModel.onIntent(AudiobookPlayerIntent.ChooseSettlePosition(bar)) },
                onTimeout = { viewModel.onIntent(AudiobookPlayerIntent.DismissSettleBar(bar)) },
                modifier = Modifier.navigationBarsPadding(),
                audiobookTrackCount = state.trackCount,
                resolving = state.prompt.isResolving,
            )
        }
    }

    val sleepRemainingMs = state.sleepRemainingMs
    if (state.sleepWarning && sleepRemainingMs != null) {
        SleepTimerEndingPrompt(
            remainingMs = sleepRemainingMs,
            onKeepListening = { minutes -> viewModel.onIntent(AudiobookPlayerIntent.StartSleepTimer(minutes * 60_000L)) },
            onLetEnd = { viewModel.onIntent(AudiobookPlayerIntent.DismissSleepTimerWarning) },
        )
    }

    state.prompt.conflict?.let { conflict ->
        PositionConflictDialog(
            conflict = conflict,
            onUseLocal = { viewModel.onIntent(AudiobookPlayerIntent.UseLocalPosition) },
            onUseRemote = { viewModel.onIntent(AudiobookPlayerIntent.UseRemotePosition) },
            serverName = state.prompt.remoteName,
            thisDeviceName = state.prompt.thisDeviceName,
            isResolving = state.prompt.isResolving,
            resolvingSide = state.prompt.resolvingSide,
            error = if (state.prompt.error) "error" else null,
        )
    }
}

private fun bookProgressPercent(state: AudiobookPlayerViewState): Int? {
    val lengths = state.trackDurationsMs?.takeIf { it.size == state.trackCount }
        ?: listOf(state.totalDurationMs).takeIf { state.trackCount == 1 }
        ?: return null
    val total = lengths.sum().takeIf { it > 0 } ?: return null
    val elapsed = lengths.take(state.currentTrackIndex.coerceAtLeast(0)).sum() + state.currentPositionMs
    return (elapsed.toDouble() / total * 100).toInt().coerceIn(0, 100)
}
