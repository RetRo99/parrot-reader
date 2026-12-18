package com.retro99.database.implementation.dao.copy

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.copy.CopyJobEntity
import com.retro99.database.api.copy.CopyJobsDatabase
import com.retro99.database.implementation.Copy_job
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.library.copyJobKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class CopyJobsSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : CopyJobsDatabase {
    override suspend fun upsert(job: CopyJobEntity) {
        databaseManager.write {
            transaction {
                // A job started under an id renamed since (QA-BUG-1117) lands on the new key; a deleted book's job is still saved.
                val source = copyJobKey(job.sourceKey) ?: job.sourceKey
                val target = copyJobKey(job.targetKey)
                copyJobQueries.upsertJob(
                    job.jobId, source, job.sourceServerId, job.sourceFilePath, job.mediaType,
                    job.title, job.sizeBytes, job.localProfileId, job.state, job.failure, job.stagingPath,
                    job.downloadedBytes, target, job.targetMediaType, job.transferId, job.createdAt,
                    job.updatedAt, job.targetSource, job.targetServerId, job.authors, job.uploadUrl,
                    job.uploadedBytes, job.uploadedFiles,
                )
            }
        }
    }

    override suspend fun get(jobId: String): CopyJobEntity? =
        databaseManager.read { copyJobQueries.getJob(jobId).executeAsOneOrNull()?.toEntity() }

    override suspend fun getUnfinished(finishedStates: List<String>): List<CopyJobEntity> =
        databaseManager.read { copyJobQueries.getUnfinishedJobs(finishedStates).executeAsList().map { row -> row.toEntity() } }

    override fun observeAll(): Flow<List<CopyJobEntity>> =
        databaseManager.observe { copyJobQueries.getAllJobs().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { row -> row.toEntity() } }

    override suspend fun delete(jobId: String) {
        databaseManager.write { copyJobQueries.deleteJob(jobId) }
    }

    override suspend fun deleteAll() {
        databaseManager.write { copyJobQueries.deleteAllJobs() }
    }
}

private fun Copy_job.toEntity() = CopyJobEntity(
    jobId = job_id,
    sourceKey = source_key,
    sourceServerId = source_server_id,
    sourceFilePath = source_file_path,
    mediaType = media_type,
    title = title,
    sizeBytes = size_bytes,
    localProfileId = local_profile_id,
    state = state,
    failure = failure,
    stagingPath = staging_path,
    downloadedBytes = downloaded_bytes,
    targetKey = target_key,
    targetMediaType = target_media_type,
    transferId = transfer_id,
    createdAt = created_at,
    updatedAt = updated_at,
    targetSource = target_source,
    targetServerId = target_server_id,
    authors = authors,
    uploadUrl = upload_url,
    uploadedBytes = uploaded_bytes,
    uploadedFiles = uploaded_files,
)
