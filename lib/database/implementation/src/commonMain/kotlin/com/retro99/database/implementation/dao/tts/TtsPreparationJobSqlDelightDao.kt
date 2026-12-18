package com.retro99.database.implementation.dao.tts

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.database.api.tts.TtsPreparationJobEntity
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Tts_preparation_jobs
import com.retro99.database.implementation.dao.library.bookWriteTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class TtsPreparationJobSqlDelightDao(
    private val databaseManager: DatabaseManager,
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private val database get() = databaseManager.getDatabase()
    private val queries get() = database.ttsPreparationJobQueries

    fun observeQueue(): Flow<List<TtsPreparationJobEntity>> = databaseManager
        .observe { ttsPreparationJobQueries.observeQueue().asFlow().mapToList(Dispatchers.IO) }
        .map { rows -> rows.map { row -> row.toEntity() } }

    suspend fun queue(): List<TtsPreparationJobEntity> = databaseManager.read {
        ttsPreparationJobQueries.selectQueue().executeAsList().map { row -> row.toEntity() }
    }

    suspend fun get(jobId: String): TtsPreparationJobEntity? = databaseManager.read {
        ttsPreparationJobQueries.getJob(jobId).executeAsOneOrNull()?.toEntity()
    }

    /**
     * The limit and the de-duplication are checked inside the transaction that inserts, so
     * two presses at once cannot both find room for the tenth chapter. The unique index on
     * the identity columns is the last word either way.
     */
    suspend fun add(asked: TtsPreparationJobEntity, limit: Int): Long? = databaseManager.write {
        database.transactionWithResult {
            // A press on a book renamed since (QA-BUG-1117) queues under the new id, so de-duplication sees its jobs.
            val job = database.bookWriteTarget(asked.bookId)?.let { asked.copy(bookId = it) } ?: return@transactionWithResult TtsPreparationJobDatabase.ADD_BOOK_GONE
            val existing = queries.selectQueue().executeAsList()
            val already = existing.any { row ->
                row.book_id == job.bookId &&
                    row.server_id == job.serverId &&
                    row.chapter_href == job.chapterHref &&
                    row.voice_id == job.voiceId &&
                    row.model_version == job.modelVersion &&
                    row.rate_hundredths == job.rateHundredths.toLong() &&
                    row.pitch_hundredths == job.pitchHundredths.toLong()
            }
            if (already || existing.size >= limit) return@transactionWithResult null
            // A positive sequence is a removed job's place, handed on to its replacement.
            val sequence = job.sequence.takeIf { it > 0 } ?: queries.nextSequence().executeAsOne()
            val timestamp = now()
            queries.insertJob(
                job_id = job.jobId,
                book_id = job.bookId,
                server_id = job.serverId,
                chapter_href = job.chapterHref,
                chapter_title = job.chapterTitle,
                voice_id = job.voiceId,
                model_version = job.modelVersion,
                rate_hundredths = job.rateHundredths.toLong(),
                pitch_hundredths = job.pitchHundredths.toLong(),
                voice_kind = job.voiceKind,
                start_sentence_index = job.startSentenceIndex.toLong(),
                origin = job.origin,
                sequence = sequence,
                status = job.status,
                attempt_count = job.attemptCount.toLong(),
                extraction_version = job.extractionVersion.toLong(),
                created_at = timestamp,
                updated_at = timestamp,
                system_voice_engine = job.systemVoiceEngine,
                system_voice_name = job.systemVoiceName,
                system_voice_locale = job.systemVoiceLocale,
            )
            sequence
        }
    }

    suspend fun setStatus(jobId: String, status: String) {
        databaseManager.write { queries.setStatus(status = status, updated_at = now(), job_id = jobId) }
    }

    suspend fun countAttempt(jobId: String) {
        databaseManager.write { queries.countAttempt(updated_at = now(), job_id = jobId) }
    }

    suspend fun releaseRunningClaims() {
        databaseManager.write { queries.releaseRunningClaims(now()) }
    }

    suspend fun remove(jobId: String) {
        databaseManager.write { queries.deleteJob(jobId) }
    }

    suspend fun removeAll() {
        databaseManager.write { queries.deleteAllJobs() }
    }

    suspend fun removeForBook(bookId: String) {
        databaseManager.write { queries.deleteJobsForBook(bookId) }
    }

    private fun Tts_preparation_jobs.toEntity() = TtsPreparationJobEntity(
        jobId = job_id,
        bookId = book_id,
        serverId = server_id,
        chapterHref = chapter_href,
        chapterTitle = chapter_title,
        voiceId = voice_id,
        modelVersion = model_version,
        rateHundredths = rate_hundredths.toInt(),
        pitchHundredths = pitch_hundredths.toInt(),
        voiceKind = voice_kind,
        startSentenceIndex = start_sentence_index.toInt(),
        origin = origin,
        sequence = sequence,
        status = status,
        attemptCount = attempt_count.toInt(),
        extractionVersion = extraction_version.toInt(),
        createdAtMs = created_at,
        updatedAtMs = updated_at,
        systemVoiceEngine = system_voice_engine,
        systemVoiceName = system_voice_name,
        systemVoiceLocale = system_voice_locale,
    )
}

internal class TtsPreparationJobDatabaseImpl(
    private val dao: TtsPreparationJobSqlDelightDao,
) : TtsPreparationJobDatabase {
    override fun observeQueue(): Flow<List<TtsPreparationJobEntity>> = dao.observeQueue()
    override suspend fun queue(): List<TtsPreparationJobEntity> = dao.queue()
    override suspend fun get(jobId: String): TtsPreparationJobEntity? = dao.get(jobId)
    override suspend fun add(job: TtsPreparationJobEntity, limit: Int): Long? = dao.add(job, limit)
    override suspend fun setStatus(jobId: String, status: String) { dao.setStatus(jobId, status) }
    override suspend fun countAttempt(jobId: String) { dao.countAttempt(jobId) }
    override suspend fun releaseRunningClaims() { dao.releaseRunningClaims() }
    override suspend fun remove(jobId: String) { dao.remove(jobId) }
    override suspend fun removeAll() { dao.removeAll() }
    override suspend fun removeForBook(bookId: String) { dao.removeForBook(bookId) }
}
