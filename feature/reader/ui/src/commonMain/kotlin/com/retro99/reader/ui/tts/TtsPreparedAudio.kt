package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import okio.Path

/**
 * Prepared audio is AAC in an MPEG-4 container; version 2 manifests describe `.m4a` files.
 * Version 3: version 2 audio could be half silence on phones with large AAC input buffers
 * (RA-18), so it is not prepared any more and its cloud copies sit at other paths.
 */
internal const val PREPARED_AUDIO_EXTENSION = "m4a"
internal const val PREPARED_MANIFEST_VERSION = 3

@Serializable
internal data class PreparedChapterId(val bookId: String, val serverId: String?, val chapterHref: String)

/**
 * [language] (RA-62): the Supertonic key language, [supertonicKeyLanguage]: a non-English
 * Supertonic book's code, else null. Never written when null, so every other chapter's
 * manifest, settings and cloud path stay exactly as before.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PreparedVoiceSettings(
    val voiceId: String?,
    val modelVersion: String?,
    val rate: Float,
    val pitch: Float,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val language: String? = null,
) {
    /** These settings for a book in [bookLanguage] (BCP 47, null when unknown). */
    fun forBook(bookLanguage: String?) = copy(language = supertonicKeyLanguage(voiceId, bookLanguage))
}

/**
 * One sentence of a prepared chapter. [encoder] is the codec that wrote its file and
 * [primingUs] that codec's priming at the file's start, when known (RA-25): playback skips
 * exactly that much. A file with no record (older, or from another device) plays whole.
 * Both stay out of manifest.json, whose shape older builds read strictly and delete a chapter
 * over (F5d): the store keeps them in [PREPARED_PRIMING_FILE] beside it, and cloud copies drop them.
 */
@Serializable
internal data class PreparedSentenceEntry(
    val key: String,
    val durationMs: Long? = null,
    val bytes: Long = 0,
    @Transient val encoder: String? = null,
    @Transient val primingUs: Long? = null,
)

internal fun isPreparedSentenceKey(key: String): Boolean =
    key.length == 64 && key.all { character -> character in '0'..'9' || character in 'a'..'f' }

/** The chapter folder's record of each sentence's encoder and priming (RA-25, F5d). */
internal const val PREPARED_PRIMING_FILE = "priming.json"

@Serializable
internal data class PreparedSentencePriming(
    val key: String,
    val encoder: String? = null,
    val primingUs: Long? = null,
    /** The size of the file the record was made for (RA-60); a record without it predates that check. */
    val bytes: Long? = null,
)

/** Reads the priming keys a manifest written before F5d may still carry. */
@Serializable
internal data class LegacyPrimingManifest(val sentences: List<PreparedSentencePriming> = emptyList())

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PreparedChapterManifest(
    @Required val formatVersion: Int = PREPARED_MANIFEST_VERSION,
    val bookId: String,
    val serverId: String?,
    val chapterHref: String,
    val voiceId: String?,
    val modelVersion: String?,
    val rate: Float,
    val pitch: Float,
    val createdTimeMs: Long,
    val sentences: List<PreparedSentenceEntry>,
    val complete: Boolean = false,
    val totalBytes: Long = 0,
    val lastUsedTimeMs: Long? = null,
    /** RA-62: [PreparedVoiceSettings.language]; absent for every chapter but non-English Supertonic. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val language: String? = null,
)

/** WAV in, prepared audio out. Callers can supply a host fake. */
fun interface TtsPreparedAudioEncoder {
    suspend fun encode(wav: Path, output: Path): PreparedAudioEncoding
}

sealed interface PreparedAudioEncoding {
    /** [encoder] and [primingUs]: the codec that wrote [file] and its known priming (RA-25), when known. */
    data class Success(
        val file: Path,
        val durationMs: Long,
        val encoder: String? = null,
        val primingUs: Long? = null,
    ) : PreparedAudioEncoding
    data object Failure : PreparedAudioEncoding
}

/**
 * One sentence's outcome. [workMs] is the time synthesis and encoding took, without any
 * wait for the synthesis turn; null when nothing was generated (already prepared, copied
 * from another chapter, or made from a cached WAV), which is no measure of this voice.
 */
internal data class PreparedSentenceWork(
    val encoding: PreparedAudioEncoding,
    val workMs: Long? = null,
    val speechFailure: SpeechFailure? = null,
)

internal data class PreparedAudioFile(
    val file: Path,
    val durationMs: Long,
    val encoder: String? = null,
    val primingUs: Long? = null,
) {
    /** For playback: the file starts after its known priming, and is that much shorter (RA-25). */
    fun playbackResult(): TtsSynthesisResult = TtsSynthesisResult(
        TtsSynthesisStatus.SUCCESS, file,
        durationMs = preparedPlaybackDurationMs(durationMs, primingUs),
        primingUs = playablePrimingUs(durationMs, primingUs),
        cached = true,
    )
}

/** The recorded priming playback skips; null when there is none, or it is not shorter than the file (RA-25). */
internal fun playablePrimingUs(durationMs: Long, primingUs: Long?): Long? =
    primingUs?.takeIf { priming -> priming > 0L && priming / 1_000 < durationMs }

/** A prepared file's length as played: without its skipped priming. */
internal fun preparedPlaybackDurationMs(durationMs: Long, primingUs: Long?): Long =
    durationMs - (playablePrimingUs(durationMs, primingUs) ?: 0L) / 1_000

/** A live sentence's WAV, offered for saving into its prepared chapter once it was heard. */
internal data class TtsPreparedLiveAudioSave(
    val id: PreparedChapterId,
    val settings: PreparedVoiceSettings,
    /** Resolved by the background save worker only after the WAV has been heard. */
    val keys: Lazy<List<String>?>,
    val sentenceIndex: Int,
    val wav: Path,
) {
    val key: String? get() = keys.value?.getOrNull(sentenceIndex)
}

/**
 * The prepared-chapter store as sentence generation and playback see it. Android's
 * [TtsPreparedStore] implements it; an iPhone reader of downloaded chapters can later.
 */
internal interface TtsPreparedAudioFiles {
    fun findAudio(id: PreparedChapterId, key: String, markUsed: Boolean = false): PreparedAudioFile?

    /** The key in any chapter, for text that repeats across chapters. */
    fun findAudio(key: String, markUsed: Boolean = true): PreparedAudioFile?

    fun add(id: PreparedChapterId, key: String, audio: Path, durationMs: Long, encoder: String? = null, primingUs: Long? = null)

    fun addAutomatically(
        id: PreparedChapterId,
        key: String,
        audio: Path,
        durationMs: Long,
        currentlyPlaying: PreparedChapterId?,
        checkpointHref: String,
        encoder: String? = null,
        primingUs: Long? = null,
    ): Boolean

    fun playableChapter(id: PreparedChapterId): PreparedChapterManifest?

    fun readLive(id: PreparedChapterId): Boolean
}
