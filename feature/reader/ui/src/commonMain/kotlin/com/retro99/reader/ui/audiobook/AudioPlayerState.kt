package com.retro99.reader.ui.audiobook

import com.retro99.reader.domain.queue.QueuedAudiobook

import com.retro99.reader.ui.playback.AudioExtras
data class AudioPlayerState(
    val bookUuid: String = "",
    val bookTitle: String = "",
    val bookAuthor: String? = null,
    val bookProgressPercent: Int? = null,
    val autoplayBlocked: Boolean = false,
    val missingFiles: Boolean = false,
    val bookCoverUrl: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isLoading: Boolean = false,
    val currentPositionMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val currentTrackIndex: Int = 0,
    val trackCount: Int = 0,
    val trackTitles: List<String> = emptyList(),
    /** Each track's or chapter's length, in the order of [trackTitles]; empty while unknown. */
    val trackLengthsMs: List<Long> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    /** Listening time left in the whole book at [playbackSpeed]; null when the tracks' lengths aren't known. */
    val bookTimeLeftMs: Long? = null,
    /** The book has chapters: [trackTitles], [trackCount], [currentTrackIndex] and the times are the chapters', not the files'. */
    val byChapter: Boolean = false,
    /** Listening time left in the current chapter at [playbackSpeed]; null when the screen shows files. */
    val chapterTimeLeftMs: Long? = null,
    val error: String? = null,
    val sleepEndAnnouncement: Boolean = false,
    val sleepFading: Boolean = false,
    val sleepRemainingMs: Long? = null,
    val sleepChosenMs: Long? = null,
    val sleepCustomMinutes: Int = 5,
    val sleepExtendMinutes: Int = AUDIOBOOK_SLEEP_EXTEND_MINUTES,
    val queue: List<QueueRowModel> = emptyList(),
    val queueDropped: String? = null,
    val audioExtras: AudioExtras = AudioExtras(),
    val canSkipSilence: Boolean = false,
    val canBoostVolume: Boolean = false,
)

data class AudioPlayerCallbacks(
    val onPlayPause: () -> Unit,
    val onSkipForward: () -> Unit,
    val onSkipBackward: () -> Unit,
    val onPreviousTrack: () -> Unit,
    val onNextTrack: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onSelectTrack: (Int) -> Unit,
    val onSpeedChange: (Float) -> Unit,
    val onClose: () -> Unit,
    val onRetry: () -> Unit = {},
    val onMissingFiles: () -> Unit = onClose,
    val onStartSleepTimer: (Long) -> Unit = {},
    val onCustomSleepTimer: (Int) -> Unit = {},
    val onExtendSleepTimer: () -> Unit = {},
    val onCancelSleepTimer: () -> Unit = {},
    val onQueueMove: (from: Int, to: Int) -> Unit = { _, _ -> },
    val onQueueRemove: (QueuedAudiobook) -> Unit = {},
    val onQueueClear: () -> Unit = {},
    val onQueueAllowMobileData: (QueuedAudiobook) -> Unit = {},
    val onQueueNoticeSeen: () -> Unit = {},
    val onAudioExtrasChange: (AudioExtras) -> Unit = {},
    val onSeekInChapter: (chapterIndex: Int, positionMs: Long) -> Unit = { _, _ -> },
)
