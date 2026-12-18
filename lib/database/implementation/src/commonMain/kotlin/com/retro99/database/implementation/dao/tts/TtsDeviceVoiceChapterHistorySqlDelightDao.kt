package com.retro99.database.implementation.dao.tts

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryDatabase
import com.retro99.database.api.tts.TtsDeviceVoiceChapterHistoryEntity
import com.retro99.database.api.tts.TtsDeviceVoiceSentenceCompletion
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.library.bookWriteTarget
import com.retro99.database.implementation.Tts_device_voice_chapter_history
import com.retro99.database.implementation.mergeTtsHeardSentenceIndices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class TtsDeviceVoiceChapterHistorySqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val database get() = databaseManager.getDatabase()
    private val queries get() = database.ttsAutomaticPreparationQueries

    fun observeAll(): Flow<List<TtsDeviceVoiceChapterHistoryEntity>> =
        databaseManager.observe { ttsAutomaticPreparationQueries.selectAllDeviceVoiceHistory().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { row -> row.toEntity() } }

    suspend fun recordFinishedSentence(asked: TtsDeviceVoiceSentenceCompletion) {
        if (asked.bookId.isBlank() || asked.chapterHref.isBlank() ||
            asked.sentenceCount <= 0 || asked.sentenceIndex !in 0 until asked.sentenceCount ||
            asked.contentFingerprint.isBlank()
        ) return
        databaseManager.write {
            database.transaction {
                val completion = database.bookWriteTarget(asked.bookId)?.let { asked.copy(bookId = it) } ?: return@transaction
                val serverId = completion.serverId.orEmpty()
                val chapterHref = completion.chapterHref.substringBefore('#').trimStart('/')
                val old = queries.getDeviceVoiceHistory(
                    book_id = completion.bookId,
                    server_id = serverId,
                    chapter_href = chapterHref,
                ).executeAsOneOrNull()
                val indices = mergeTtsHeardSentenceIndices(
                    previous = old?.heard_sentence_indices?.toIndices().orEmpty(),
                    previousFingerprint = old?.content_fingerprint.orEmpty(),
                    fingerprint = completion.contentFingerprint,
                    sentenceIndex = completion.sentenceIndex,
                    sentenceCount = completion.sentenceCount,
                )
                queries.upsertDeviceVoiceHistory(
                    book_id = completion.bookId,
                    server_id = serverId,
                    chapter_href = chapterHref,
                    last_heard_at = completion.completedAtMs,
                    last_sentence_index = completion.sentenceIndex.toLong(),
                    voice_kind = completion.voiceKind,
                    voice_id = completion.voiceId,
                    model_version = completion.modelVersion,
                    rate_hundredths = completion.rateHundredths.toLong(),
                    pitch_hundredths = completion.pitchHundredths.toLong(),
                    sentence_count = completion.sentenceCount.toLong(),
                    content_fingerprint = completion.contentFingerprint,
                    heard_sentence_indices = indices.joinToString(","),
                    system_voice_engine = completion.systemVoiceEngine,
                    system_voice_name = completion.systemVoiceName,
                    system_voice_locale = completion.systemVoiceLocale,
                )
            }
        }
    }

    private fun Tts_device_voice_chapter_history.toEntity() = TtsDeviceVoiceChapterHistoryEntity(
        bookId = book_id,
        serverId = server_id,
        chapterHref = chapter_href,
        lastHeardAtMs = last_heard_at,
        lastSentenceIndex = last_sentence_index.toInt(),
        voiceKind = voice_kind,
        voiceId = voice_id,
        modelVersion = model_version,
        rateHundredths = rate_hundredths.toInt(),
        pitchHundredths = pitch_hundredths.toInt(),
        sentenceCount = sentence_count.toInt(),
        contentFingerprint = content_fingerprint,
        heardSentenceIndices = heard_sentence_indices.toIndices(),
        systemVoiceEngine = system_voice_engine,
        systemVoiceName = system_voice_name,
        systemVoiceLocale = system_voice_locale,
    )

    private fun String.toIndices(): List<Int> = split(',').mapNotNull(String::toIntOrNull).distinct().sorted()
}

internal class TtsDeviceVoiceChapterHistoryDatabaseImpl(
    private val dao: TtsDeviceVoiceChapterHistorySqlDelightDao,
) : TtsDeviceVoiceChapterHistoryDatabase {
    override fun observeAll() = dao.observeAll()
    override suspend fun recordFinishedSentence(completion: TtsDeviceVoiceSentenceCompletion) =
        dao.recordFinishedSentence(completion)
}
