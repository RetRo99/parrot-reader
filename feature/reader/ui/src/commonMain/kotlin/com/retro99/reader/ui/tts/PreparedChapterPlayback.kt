package com.retro99.reader.ui.tts

import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import okio.Path.Companion.toPath

/** A chapter's sentences matched to prepared audio, and the rate that audio was made at. */
internal class PreparedChapterMatch(val entries: List<PreparedSentenceEntry?>, val synthesisRate: Float) {
    /** Each matched sentence's playing length: its known priming is skipped (RA-25), as on the phones. */
    val durationsMs: List<Long?>
        get() = entries.map { entry -> entry?.durationMs?.let { preparedPlaybackDurationMs(it, entry.primingUs) } }
}

/**
 * Each of [texts] (a chapter's sentences, in order) with the entry [manifest] holds for it, or
 * null where it holds none. A sentence's key is remade from its text and the manifest's own
 * voice, speed and pitch, exactly as preparation made it, so audio is only ever given to the
 * text it was made from. Used by the web, which plays chapters other devices prepared.
 */
internal fun preparedSentenceAudio(manifest: PreparedChapterManifest, texts: List<String>): PreparedChapterMatch {
    val keyer = TtsAudioCacheStore("/".toPath())
    val byKey = manifest.sentences.associateBy { it.key }
    val language = supertonicKeyLanguage(manifest.voiceId, manifest.language)
    fun keyAt(rate: Float, text: String) = keyer.key(manifest.voiceId.orEmpty(), manifest.modelVersion, rate, manifest.pitch, text, language)
    val rate = preparedSynthesisRate(manifest.voiceId, manifest.rate) { rate -> texts.any { keyAt(rate, it) in byKey } }
    return PreparedChapterMatch(texts.map { text -> byKey[keyAt(rate, text)] }, rate)
}

/** What a chapter's opened audio is remembered by: the archive and the very texts it was matched to. */
internal fun preparedMemoKey(contentHash: String, texts: List<String>): Any = contentHash to texts

/**
 * The prepared download [transferId]'s row once it ended, or null when [budgetMs] ran out. It is
 * not waited for past its first error: the engine's retries can take minutes, and read aloud
 * speaks with the browser's voice meanwhile. The transfer itself goes on.
 */
internal suspend fun awaitPreparedDownload(rows: Flow<List<BookFileTransfer>>, transferId: String, budgetMs: Long): BookFileTransfer? =
    withTimeoutOrNull(budgetMs) {
        rows.mapNotNull { list -> list.firstOrNull { it.transferId == transferId } }
            .first { it.state in ENDED_TRANSFER_STATES || it.attemptCount > 0 || it.lastError != null || it.willRetry }
    }

private val ENDED_TRANSFER_STATES = setOf("completed", "failed", "cancelled")

/**
 * The prepared archives the cloud holds for [chapterHref], made with any settings, as the
 * phones' download queue filters them; in path order, so the choice is the same every time.
 */
internal fun preparedCloudFiles(files: List<CloudBookFileRecord>, chapterHref: String): List<CloudBookFileRecord> {
    val prefix = TtsPreparedChapterArchive().chapterPathPrefix(chapterHref)
    return files.filter { file ->
        file.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true) &&
            file.status == "available" &&
            file.relativePath.startsWith(prefix) &&
            file.sizeBytes > 0
    }.sortedBy { it.relativePath }
}
