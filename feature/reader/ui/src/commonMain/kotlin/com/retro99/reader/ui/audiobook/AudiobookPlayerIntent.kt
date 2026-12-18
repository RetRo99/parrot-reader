package com.retro99.reader.ui.audiobook

import com.retro99.base.ui.BaseIntent
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.playback.AudioExtras

sealed interface AudiobookPlayerIntent : BaseIntent {
    data object Retry : AudiobookPlayerIntent
    data object PlayPauseClicked : AudiobookPlayerIntent
    data object SkipForwardClicked : AudiobookPlayerIntent
    data object SkipBackwardClicked : AudiobookPlayerIntent
    data object NextTrackClicked : AudiobookPlayerIntent
    data object PreviousTrackClicked : AudiobookPlayerIntent
    data class SeekTo(val positionMs: Long) : AudiobookPlayerIntent

    /** A seek on the chapter bar: [positionMs] into chapter [chapterIndex], the one the drag began in. */
    data class SeekInChapter(val chapterIndex: Int, val positionMs: Long) : AudiobookPlayerIntent
    data class SelectTrack(val trackIndex: Int) : AudiobookPlayerIntent
    data class PlaybackSpeedChanged(val speed: Float) : AudiobookPlayerIntent
    data class StartSleepTimer(val durationMs: Long) : AudiobookPlayerIntent
    data class StartCustomSleepTimer(val minutes: Int) : AudiobookPlayerIntent
    data object ExtendSleepTimer : AudiobookPlayerIntent
    data class AudioExtrasChanged(val extras: AudioExtras) : AudiobookPlayerIntent
    data object CancelSleepTimer : AudiobookPlayerIntent
    data object DismissSleepTimerWarning : AudiobookPlayerIntent
    data object UseLocalPosition : AudiobookPlayerIntent
    data object UseRemotePosition : AudiobookPlayerIntent
    data class DismissSettleBar(val shown: PositionSettleUi) : AudiobookPlayerIntent
    data class ChooseSettlePosition(val shown: PositionSettleUi) : AudiobookPlayerIntent
    data class QueueMove(val from: Int, val to: Int) : AudiobookPlayerIntent
    data class QueueRemove(val book: QueuedAudiobook) : AudiobookPlayerIntent
    data object QueueClear : AudiobookPlayerIntent
    data class QueueAllowMobileData(val book: QueuedAudiobook) : AudiobookPlayerIntent
    data object QueueNoticeSeen : AudiobookPlayerIntent
}
