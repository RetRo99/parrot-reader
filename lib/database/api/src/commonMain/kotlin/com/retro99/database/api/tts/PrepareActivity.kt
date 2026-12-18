package com.retro99.database.api.tts

import kotlinx.coroutines.flow.Flow

/** A chapter file this device entered going forward, and when. */
data class PrepareActivityEntry(
    val chapterHref: String,
    val enteredAtMs: Long,
)

/**
 * One device's reading and listening in one book (docs/prepare-smart-plan.md, B3). Each row has
 * one writer: the device in its key. Rows of other devices arrive through Parrot Cloud.
 */
data class PrepareActivityEntity(
    val deviceId: String,
    val bookId: String,
    val serverId: String,
    val chapterHref: String,
    val lastActiveAtMs: Long,
    val lastListenedAtMs: Long? = null,
    /** "phone" or "tablet"; null when unknown. */
    val deviceKind: String? = null,
    val voiceKind: String? = null,
    val voiceId: String? = null,
    val modelVersion: String? = null,
    val rateHundredths: Int? = null,
    val pitchHundredths: Int? = null,
    val entered: List<PrepareActivityEntry> = emptyList(),
    /** The Parrot Cloud revision this row was last sent or received at; null if never. */
    val remoteRevision: Long? = null,
)

interface PrepareActivityDatabase {
    fun observeAll(): Flow<List<PrepareActivityEntity>>
    suspend fun getAll(): List<PrepareActivityEntity>
    suspend fun get(deviceId: String, bookId: String, serverId: String): PrepareActivityEntity?
    suspend fun upsert(activity: PrepareActivityEntity)

    /** Stores [activity] only when there is no row yet or it is newer; true when it was stored. */
    suspend fun upsertIfNewer(activity: PrepareActivityEntity): Boolean
    suspend fun setRemoteRevision(deviceId: String, bookId: String, serverId: String, revision: Long)

    /** Deletes rows last active before [cutoffMs], every device's. */
    suspend fun purgeOlderThan(cutoffMs: Long)
}

/** Records this device's listening activity; reading is recorded from the position path. */
fun interface ListeningActivityRecorder {
    suspend fun recordListening(completion: TtsDeviceVoiceSentenceCompletion)
}
