package com.retro99.database.api.copy

import kotlinx.coroutines.flow.Flow

/** One copy of a book to Parrot Cloud or Storyteller (`copy_job` table). */
data class CopyJobEntity(
    val jobId: String,
    val sourceKey: String,
    val sourceServerId: String,
    val sourceFilePath: String,
    val mediaType: String,
    val title: String,
    val sizeBytes: Long?,
    val localProfileId: String,
    val state: String,
    val failure: String?,
    val stagingPath: String?,
    val downloadedBytes: Long?,
    val targetKey: String?,
    val targetMediaType: String?,
    val transferId: String?,
    val createdAt: String,
    val updatedAt: String,
    /** Copy source prefix the copy goes to: `library` (Parrot Cloud) or `storyteller`. */
    val targetSource: String = "library",
    val targetServerId: String? = null,
    /** JSON list of names. */
    val authors: String? = null,
    val uploadUrl: String? = null,
    val uploadedBytes: Long? = null,
    val uploadedFiles: Long = 0,
)

interface CopyJobsDatabase {
    suspend fun upsert(job: CopyJobEntity)

    suspend fun get(jobId: String): CopyJobEntity?

    /** Jobs in none of [finishedStates], oldest first. */
    suspend fun getUnfinished(finishedStates: List<String>): List<CopyJobEntity>

    fun observeAll(): Flow<List<CopyJobEntity>>

    suspend fun delete(jobId: String)

    suspend fun deleteAll()
}
