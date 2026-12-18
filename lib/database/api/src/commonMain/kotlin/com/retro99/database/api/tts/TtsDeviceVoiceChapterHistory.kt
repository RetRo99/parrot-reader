package com.retro99.database.api.tts

import kotlinx.coroutines.flow.Flow

data class TtsDeviceVoiceSentenceCompletion(
    val bookId: String,
    val serverId: String?,
    val chapterHref: String,
    val completedAtMs: Long,
    val sentenceIndex: Int,
    val voiceKind: String,
    val voiceId: String?,
    val modelVersion: String?,
    val rateHundredths: Int,
    val pitchHundredths: Int,
    val sentenceCount: Int,
    val contentFingerprint: String,
    val systemVoiceEngine: String? = null,
    val systemVoiceName: String? = null,
    val systemVoiceLocale: String? = null,
)

data class TtsDeviceVoiceChapterHistoryEntity(
    val bookId: String,
    val serverId: String,
    val chapterHref: String,
    val lastHeardAtMs: Long,
    val lastSentenceIndex: Int,
    val voiceKind: String,
    val voiceId: String?,
    val modelVersion: String?,
    val rateHundredths: Int,
    val pitchHundredths: Int,
    val sentenceCount: Int,
    val contentFingerprint: String,
    val heardSentenceIndices: List<Int>,
    val systemVoiceEngine: String?,
    val systemVoiceName: String?,
    val systemVoiceLocale: String?,
) {
    val isFullyListened: Boolean
        get() = sentenceCount > 0 && heardSentenceIndices.size == sentenceCount &&
            heardSentenceIndices.indices.all { index -> heardSentenceIndices[index] == index }
}

interface TtsDeviceVoiceChapterHistoryDatabase {
    fun observeAll(): Flow<List<TtsDeviceVoiceChapterHistoryEntity>>
    suspend fun recordFinishedSentence(completion: TtsDeviceVoiceSentenceCompletion)
}
