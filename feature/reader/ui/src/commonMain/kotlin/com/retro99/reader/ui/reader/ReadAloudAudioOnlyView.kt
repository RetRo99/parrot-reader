package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.IntentDispatcher
import com.retro99.reader.ui.audiobook.AudioPlayerCallbacks
import com.retro99.reader.ui.audiobook.AudioPlayerScreen
import com.retro99.reader.ui.audiobook.AudioPlayerState
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_tts_read_aloud

@Composable
internal fun ReadAloudAudioOnlyView(
    viewState: ReaderViewState,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    onExit: () -> Unit,
) {
    val backHandlerState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = backHandlerState,
        onBackCompleted = { onExit() },
    )

    KeepScreenOn(enabled = viewState.isPlaying)

    val chapters = viewState.tableOfContents
    val currentChapterHref = viewState.currentPosition?.href
    val currentChapterIndex = chapters.indexOfFirst { it.href == currentChapterHref }

    val audioPlayerState = AudioPlayerState(
        bookUuid = viewState.bookUuid,
        bookTitle = viewState.bookTitle,
        bookCoverUrl = viewState.bookCoverUrl,
        isPlaying = viewState.isPlaying,
        isBuffering = !viewState.isAudioPlayerReady,
        isLoading = false,
        currentPositionMs = viewState.currentAudioPositionMs,
        totalDurationMs = viewState.totalDurationMs ?: 0L,
        currentTrackIndex = currentChapterIndex,
        trackCount = chapters.size,
        trackTitles = chapters.map { it.title },
        playbackSpeed = viewState.currentSettings?.playbackSpeed ?: 1.0f,
        error = null,
        sleepRemainingMs = viewState.sleepTimerRemainingMs,
        sleepChosenMs = viewState.sleepTimerChosenMs,
        sleepCustomMinutes = viewState.sleepCustomMinutes,
        sleepExtendMinutes = SLEEP_EXTEND_MINUTES,
    )

    val callbacks = AudioPlayerCallbacks(
        onPlayPause = { intentDispatcher(ReaderIntent.TogglePlayback) },
        onSkipForward = { intentDispatcher(ReaderIntent.SkipForward()) },
        onSkipBackward = { intentDispatcher(ReaderIntent.SkipBackward()) },
        onPreviousTrack = { intentDispatcher(ReaderIntent.GoToPreviousChapterAndPlay) },
        onNextTrack = { intentDispatcher(ReaderIntent.GoToNextChapterAndPlay) },
        onSeek = { positionMs -> intentDispatcher(ReaderIntent.SeekTo(positionMs)) },
        onSelectTrack = { index ->
            val chapter = chapters.getOrNull(index)
            if (chapter != null) {
                intentDispatcher(ReaderIntent.GoToChapterAndPlay(chapter.href, viewState.currentPosition))
            }
        },
        onSpeedChange = { speed -> intentDispatcher(ReaderIntent.SetPlaybackSpeed(speed)) },
        onClose = onExit,
        onStartSleepTimer = { durationMs -> intentDispatcher(ReaderIntent.StartSleepTimer(durationMs)) },
        onCustomSleepTimer = { minutes -> intentDispatcher(ReaderIntent.StartCustomSleepTimer(minutes)) },
        onExtendSleepTimer = { intentDispatcher(ReaderIntent.ExtendSleepTimer) },
        onCancelSleepTimer = { intentDispatcher(ReaderIntent.CancelSleepTimer) },
    )

    AudioPlayerScreen(
        state = audioPlayerState,
        callbacks = callbacks,
        titleFallback = stringResource(StringRes.reader_tts_read_aloud),
        onBack = onExit,
    )
}
