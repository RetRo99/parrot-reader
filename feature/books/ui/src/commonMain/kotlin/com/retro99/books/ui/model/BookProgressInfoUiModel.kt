package com.retro99.books.ui.model

import com.retro99.books.domain.model.BookProgressInfoDomainModel
import com.retro99.books.domain.BookFinish

/**
 * UI model for book progress and cache information.
 */
data class BookProgressInfoUiModel(
    val bookUuid: String,
    /**
     * Local reading progress as a value between 0.0 and 1.0.
     * Null if no local progress has been recorded.
     */
    val localProgression: Double?,
    /**
     * Remote reading progress as a value between 0.0 and 1.0.
     * Null if no remote progress exists.
     */
    val remoteProgression: Double?,
    /**
     * Whether any media type is cached locally.
     */
    val hasAnyCached: Boolean,
    val hasConflict: Boolean = localProgression != null && remoteProgression != null &&
        localProgression != remoteProgression,
    val chapterIndex: Int? = null,
    val totalChapters: Int? = null,
    val totalDurationMs: Long? = null,
    val bookTimeMs: Long? = null,
    val remoteObservedAt: String? = null,
    val remoteDeviceName: String? = null,
    /** When the reading of the shown position happened (epoch millis); null when unknown. */
    val positionAtMillis: Long? = null,
    /** This copy's counted length, for "finished"; null until the reader measures it. */
    val length: com.retro99.books.domain.BookLength? = null,
) {
    /**
     * Returns the progress to display (prefers local if available).
     */
    val displayProgression: Double?
        get() = localProgression ?: remoteProgression

    /** [displayProgression] as shown: the story's share, licence left out ([BookFinish.storyProgression]). Raw stays for the finished rule. */
    val shownProgression: Double? get() = BookFinish.storyProgression(displayProgression, length)
    val shownLocalProgression: Double? get() = BookFinish.storyProgression(localProgression, length)
    val shownRemoteProgression: Double? get() = BookFinish.storyProgression(remoteProgression, length)

    /** [displayProgression] as [BookFinish.shownPercent], so no surface shows it differently. */
    val progressPercent: Int
        get() = BookFinish.shownPercent(displayProgression, length)

    /** The local progress as [BookFinish.shownPercent], or null if no local progress. */
    val localProgressPercent: Int?
        get() = localProgression?.let { BookFinish.shownPercent(it, length) }

    /** The remote progress as [BookFinish.shownPercent], or null if no remote progress. */
    val remoteProgressPercent: Int?
        get() = remoteProgression?.let { BookFinish.shownPercent(it, length) }
}

fun BookProgressInfoDomainModel.toUiModel(): BookProgressInfoUiModel {
    return BookProgressInfoUiModel(
        bookUuid = bookUuid,
        localProgression = localProgression,
        remoteProgression = remoteProgression,
        hasAnyCached = hasAnyCached,
        hasConflict = hasConflict,
        chapterIndex = chapterIndex,
        totalChapters = totalChapters,
        totalDurationMs = totalDurationMs,
        bookTimeMs = bookTimeMs,
        remoteObservedAt = remoteObservedAt,
        remoteDeviceName = remoteDeviceName,
        positionAtMillis = positionAtMillis,
        length = length,
    )
}
