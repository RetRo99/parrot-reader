package com.retro99.books.data.copy

import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.database.api.copy.CopyJobEntity
import com.retro99.database.api.copy.CopyJobsDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** R1 step 2: copy jobs are stored and read back whole, and unfinished ones resume. */
class CopyJobDataRepositoryTest {
    private val database = InMemoryCopyJobsDatabase()
    private val repository = CopyJobDataRepository(database)

    private fun job(id: String, state: CopyJobState, createdAt: String = "2026-10-16T08:00:00Z") = CopyJob(
        jobId = id,
        request = CopyRequest(
            source = CopyKey(CopySource.Audiobookshelf, "abs-item-1"),
            sourceServerId = "server-1",
            sourceFilePath = "/api/items/abs-item-1/file/42",
            mediaType = "ebook",
            title = "A Book",
            sizeBytes = 2_048,
            localProfileId = "profile-1",
        ),
        state = state,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    @Test
    fun aJobReadsBackWithEveryField() = runTest {
        val saved = job("j1", CopyJobState.Failed).copy(
            failure = CopyJobFailure.LinkRefused,
            stagingPath = "/cache/copy/j1.epub",
            downloadedBytes = 2_048,
            targetKey = CopyKey(CopySource.Library, "lib-1"),
            targetMediaType = "readaloud",
            transferId = "t-1",
        )

        repository.save(saved)

        assertEquals(saved, repository.get("j1"))
        assertEquals(listOf(saved), repository.observe().first())
        assertEquals("audiobookshelf:abs-item-1", database.rows.value.getValue("j1").sourceKey)
        assertEquals("library:lib-1", database.rows.value.getValue("j1").targetKey)
    }

    @Test
    fun aStorytellerJobReadsBackWithItsTargetAuthorsAndUpload() = runTest {
        val base = job("st", CopyJobState.Uploading)
        val saved = base.copy(
            request = base.request.copy(
                mediaType = "audiobook",
                sourceFilePath = "/api/items/abs-item-1/file/1|/api/items/abs-item-1/file/2",
                target = CopySource.Storyteller,
                targetServerId = "st-server",
                authors = listOf("Ann Lee", "Bo \"Ray\""),
            ),
            failure = CopyJobFailure.NoPermission,
            targetKey = CopyKey(CopySource.Storyteller, "new-uuid"),
            uploadUrl = "http://st.test/api/v2/books/upload/abc",
            uploadedBytes = 6_291_456,
            uploadedFiles = 1,
        )

        repository.save(saved)

        assertEquals(saved, repository.get("st"))
        val row = database.rows.value.getValue("st")
        assertEquals("storyteller", row.targetSource)
        assertEquals("st-server", row.targetServerId)
        // A Parrot Cloud copy keeps R1's defaults.
        repository.save(job("pc", CopyJobState.Queued))
        assertEquals("library", database.rows.value.getValue("pc").targetSource)
        assertEquals(CopySource.Library, repository.get("pc")?.request?.target)
    }

    @Test
    fun onlyUnfinishedJobsResumeOnStartOldestFirst() = runTest {
        repository.save(job("downloading", CopyJobState.Downloading, "2026-10-16T09:00:00Z"))
        repository.save(job("queued", CopyJobState.Queued, "2026-10-16T07:00:00Z"))
        CopyJobState.entries.filter { state -> state.isFinished }.forEach { state ->
            repository.save(job(state.name, state))
        }

        assertEquals(listOf("queued", "downloading"), repository.unfinished().map { job -> job.jobId })
    }

    @Test
    fun aRowThisVersionCannotReadIsSkipped() = runTest {
        database.rows.value = mapOf(
            "j1" to CopyJobEntity(
                jobId = "j1", sourceKey = "nowhere:1", sourceServerId = "s", sourceFilePath = "/f",
                mediaType = "ebook", title = "T", sizeBytes = null, localProfileId = "p", state = "Teleporting",
                failure = null, stagingPath = null, downloadedBytes = null, targetKey = null,
                targetMediaType = null, transferId = null, createdAt = "c", updatedAt = "u",
            ),
        )

        assertEquals(emptyList(), repository.unfinished())
        assertEquals(emptyList(), repository.observe().first())
    }

    private class InMemoryCopyJobsDatabase : CopyJobsDatabase {
        val rows = MutableStateFlow<Map<String, CopyJobEntity>>(emptyMap())

        override suspend fun upsert(job: CopyJobEntity) {
            rows.value = rows.value + (job.jobId to job)
        }

        override suspend fun get(jobId: String): CopyJobEntity? = rows.value[jobId]

        override suspend fun getUnfinished(finishedStates: List<String>): List<CopyJobEntity> =
            rows.value.values.filterNot { row -> row.state in finishedStates }.sortedBy { row -> row.createdAt }

        override fun observeAll(): Flow<List<CopyJobEntity>> = rows.map { map -> map.values.sortedBy { row -> row.createdAt } }

        override suspend fun delete(jobId: String) {
            rows.value = rows.value - jobId
        }

        override suspend fun deleteAll() {
            rows.value = emptyMap()
        }
    }
}
