package com.retro99.reader.ui.audiobook

import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.server.api.audio.AudioChapter
import com.retro99.reader.ui.playback.AudioExtras

/** One book in the Up next list, with the name it is shown by. */
data class QueueRowModel(
    val entry: QueuedAudiobook,
    val title: String,
    val author: String? = null,
    /** Why this book is not playing yet, when it is the one Up next is working on. */
    val note: QueueRowNote? = null,
)

enum class QueueRowNote { GettingReady, NeedsMobileData, TimedOut }
data class AudiobookPlayerViewState(
    val bookUuid: String = "",
    val bookTitle: String = "",
    val bookCoverUrl: String? = null,
    val bookAuthor: String? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = true,
    val currentPositionMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val currentTrackIndex: Int = 0,
    val trackCount: Int = 0,
    val trackTitles: List<String> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    /** Every track's length in playlist order, for the time left in the book; null while unknown. */
    val trackDurationsMs: List<Long>? = null,
    /** The book's chapters on its timeline, with a title each; empty when it has none (the screen then shows files). */
    val chapters: List<AudioChapter> = emptyList(),
    val isBuffering: Boolean = false,
    val error: AudiobookProblem? = null,
    val autoplayBlocked: Boolean = false,
    /** The dialog and bars about a position from somewhere else. */
    val prompt: AudiobookPromptState = AudiobookPromptState(),
    val sleepEndAnnouncement: Boolean = false,
    val sleepFading: Boolean = false,
    val sleepRemainingMs: Long? = null,
    val sleepChosenMs: Long? = null,
    val sleepWarning: Boolean = false,
    val sleepCustomMinutes: Int = 5,
    /** The Up next queue, in play order. */
    val queue: List<QueueRowModel> = emptyList(),
    /** The title of a queued book that could not be played and was taken off; empty when its name is unknown. */
    val queueDropped: String? = null,
    /** The queue started this book on the player when this one ended: the screen shows it now. */
    val advancedTo: QueuedAudiobook? = null,
    val audioExtras: AudioExtras = AudioExtras(),
    val canSkipSilence: Boolean = false,
    val canBoostVolume: Boolean = false,
)

enum class AudiobookProblem { MissingFiles, DownloadUnavailable, StreamUnavailable, Playback }
