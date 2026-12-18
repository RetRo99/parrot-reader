package com.retro99.database.api.tts

import kotlinx.coroutines.flow.Flow

data class TtsAutomaticPreparationSkip(
    val bookId: String,
    val serverId: String,
    val chapterHref: String,
    val checkpointAtMs: Long,
)

data class TtsAutomaticPreparationSummary(
    val completedAtMs: Long,
    val localNightKey: String,
    val chapterCount: Int,
    /** Null means the completed chapters belonged to more than one book. */
    val bookId: String?,
    /** How many of [chapterCount] were installed by cloud first rather than made here. */
    val cloudCount: Int = 0,
)

interface TtsAutomaticPreparationDatabase {
    fun observeSkips(): Flow<List<TtsAutomaticPreparationSkip>>
    suspend fun suppress(skip: TtsAutomaticPreparationSkip)
    suspend fun clearSuppression(bookId: String, serverId: String?, chapterHref: String)
    fun observeSummary(): Flow<TtsAutomaticPreparationSummary?>
    suspend fun recordSuccessfulChapter(
        completedAtMs: Long,
        localNightKey: String,
        bookId: String,
        fromCloud: Boolean = false,
    )
}
