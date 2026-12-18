package com.retro99.database.api.tts

/**
 * One chapter waiting to have its audio prepared, as the profile's database holds it.
 *
 * A job is identified by [bookId], [serverId], [chapterHref] and the frozen voice
 * settings — never by the href alone. [rateHundredths] and [pitchHundredths] are integer
 * hundredths rather than floats because that is exactly the comparison the prepared store
 * makes when it decides whether a chapter's audio matches the settings in use.
 *
 * [chapterTitle] is the only human text here. It is what the queue sheet and the
 * notification's private version say; it never goes into a path, a log or analytics.
 */
data class TtsPreparationJobEntity(
    val jobId: String,
    val bookId: String,
    val serverId: String?,
    val chapterHref: String,
    val chapterTitle: String?,
    val voiceId: String?,
    val modelVersion: String?,
    val rateHundredths: Int,
    val pitchHundredths: Int,
    val voiceKind: String,
    val startSentenceIndex: Int,
    /** "manual" or "automatic". */
    val origin: String,
    val sequence: Long,
    /** "queued" or "running". At most one row is running. */
    val status: String,
    val attemptCount: Int,
    val extractionVersion: Int,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    /** Validation-only snapshot. These fields never participate in the job/audio key. */
    val systemVoiceEngine: String? = null,
    val systemVoiceName: String? = null,
    val systemVoiceLocale: String? = null,
)
