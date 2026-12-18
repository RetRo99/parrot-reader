package com.retro99.database.api.tts

import kotlinx.coroutines.flow.Flow

/**
 * The durable chapter-audio preparation queue. Already profile-scoped, because the app
 * opens one database file per profile.
 *
 * Rows come back in the order the queue runs them: the one preparing now, then what the
 * user asked for in the order they asked, then what was picked automatically.
 */
interface TtsPreparationJobDatabase {

    fun observeQueue(): Flow<List<TtsPreparationJobEntity>>

    suspend fun queue(): List<TtsPreparationJobEntity>

    suspend fun get(jobId: String): TtsPreparationJobEntity?

    /**
     * Adds a job, unless the queue already holds its identity or is full. Returns the
     * sequence it was given, or null when it was not added — decided inside one transaction,
     * so two presses at once cannot both find room for the tenth chapter.
     */
    suspend fun add(job: TtsPreparationJobEntity, limit: Int): Long?

    suspend fun setStatus(jobId: String, status: String)

    suspend fun countAttempt(jobId: String)

    /**
     * Puts every claim marked running back into the queue. Called at start: a claim left
     * behind by a process that is gone owns nothing, and would otherwise block the queue.
     */
    suspend fun releaseRunningClaims()

    suspend fun remove(jobId: String)

    suspend fun removeAll()

    suspend fun removeForBook(bookId: String)

    companion object {
        /** What [add] returns for a book that is no longer in the library: nothing was queued, and retrying will not help. */
        const val ADD_BOOK_GONE: Long = -1L
    }
}
