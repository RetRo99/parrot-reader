package com.retro99.books.data.copy

import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyJobRepository
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.database.api.copy.CopyJobEntity
import com.retro99.database.api.copy.CopyJobsDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [CopyJobRepository::class])
class CopyJobDataRepository(
    @Provided private val database: CopyJobsDatabase,
) : CopyJobRepository {
    override suspend fun save(job: CopyJob) = database.upsert(job.toEntity())

    override suspend fun get(jobId: String): CopyJob? = database.get(jobId)?.toDomain()

    override suspend fun unfinished(): List<CopyJob> =
        database.getUnfinished(FINISHED_STATES).mapNotNull { row -> row.toDomain() }

    override fun observe(): Flow<List<CopyJob>> =
        database.observeAll().map { rows -> rows.mapNotNull { row -> row.toDomain() } }

    override suspend fun delete(jobId: String) = database.delete(jobId)

    override suspend fun deleteAll() = database.deleteAll()

    private companion object {
        val FINISHED_STATES = CopyJobState.entries.filter { state -> state.isFinished }.map { state -> state.name }
    }
}

private fun CopyJob.toEntity() = CopyJobEntity(
    jobId = jobId,
    sourceKey = request.source.value,
    sourceServerId = request.sourceServerId,
    sourceFilePath = request.sourceFilePath,
    mediaType = request.mediaType,
    title = request.title,
    sizeBytes = request.sizeBytes,
    localProfileId = request.localProfileId,
    state = state.name,
    failure = failure?.name,
    stagingPath = stagingPath,
    downloadedBytes = downloadedBytes,
    targetKey = targetKey?.value,
    targetMediaType = targetMediaType,
    transferId = transferId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    targetSource = request.target.prefix,
    targetServerId = request.targetServerId,
    authors = request.authors.takeIf { names -> names.isNotEmpty() }?.let { names -> Json.encodeToString(names) },
    uploadUrl = uploadUrl,
    uploadedBytes = uploadedBytes,
    uploadedFiles = uploadedFiles.toLong(),
)

/** Null for a row this version cannot read (written by a newer app): it is never run. */
private fun CopyJobEntity.toDomain(): CopyJob? {
    val source = CopyKey.parse(sourceKey) ?: return null
    val state = CopyJobState.entries.firstOrNull { entry -> entry.name == state } ?: return null
    val target = CopySource.entries.firstOrNull { entry -> entry.prefix == targetSource } ?: return null
    return CopyJob(
        jobId = jobId,
        request = CopyRequest(
            source = source,
            sourceServerId = sourceServerId,
            sourceFilePath = sourceFilePath,
            mediaType = mediaType,
            title = title,
            sizeBytes = sizeBytes,
            localProfileId = localProfileId,
            target = target,
            targetServerId = targetServerId,
            authors = authors?.let { json -> Json.decodeFromString<List<String>>(json) }.orEmpty(),
        ),
        state = state,
        failure = CopyJobFailure.entries.firstOrNull { entry -> entry.name == failure },
        stagingPath = stagingPath,
        downloadedBytes = downloadedBytes,
        targetKey = targetKey?.let(CopyKey::parse),
        targetMediaType = targetMediaType,
        transferId = transferId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        uploadUrl = uploadUrl,
        uploadedBytes = uploadedBytes,
        uploadedFiles = uploadedFiles.toInt(),
    )
}
