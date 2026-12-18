package com.retro99.reader.ui.tts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8

/** The sidecar format this build writes and reads; a newer one is ignored, silently. */
internal const val DROPBOX_SIDECAR_VERSION = 2

/**
 * The small `.json` beside an archive in Dropbox. A listing reads these only: the device never
 * downloads an archive to learn what it is. [voice] is the sender's display name for the voice;
 * [size] and [sha256] describe the archive, so a half-uploaded or replaced archive is not offered.
 * No href or title: the receiver finds its chapter by the file name's hash.
 */
@Serializable
internal data class DropboxPreparedSidecar(
    val formatVersion: Int,
    val chapterTextHash: String,
    val settings: PreparedVoiceSettings,
    val voice: String?,
    val size: Long,
    val sha256: String,
    /** Version 2: Dropbox's content hash of the archive as uploaded; a version 1 sidecar has none. Lets any device tell an intact copy from a damaged one. */
    val archiveContentHash: String? = null,
    /**
     * Version 2: hash of the chapter's sentence-key list for [settings] ([sentenceKeysHash]). The same text can chunk
     * or key differently in another Parrot version; the receiver compares it with its own keys before fetching.
     * Absent in a version 1 sidecar (no check is possible then).
     */
    val sentenceKeysHash: String? = null,
) {
    fun encode(): ByteArray = json.encodeToString(this).encodeToByteArray()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Null for junk or for a [formatVersion] newer than [DROPBOX_SIDECAR_VERSION]. */
        fun decode(bytes: ByteArray): DropboxPreparedSidecar? =
            runCatching { json.decodeFromString<DropboxPreparedSidecar>(bytes.decodeToString()) }.getOrNull()
                ?.takeIf {
                    it.formatVersion in 1..DROPBOX_SIDECAR_VERSION && it.size >= 0 &&
                        HEX64.matches(it.chapterTextHash) && HEX64.matches(it.sha256) &&
                        (it.archiveContentHash == null || HEX64.matches(it.archiveContentHash)) &&
                        (it.sentenceKeysHash == null || HEX64.matches(it.sentenceKeysHash))
                }

        private val HEX64 = Regex("[0-9a-f]{64}")
    }
}

/**
 * The text's identity: SHA-256 of the ordered sentence texts playback speaks (chunked, see
 * [dropboxChapterTextHash], the texts [TtsAudioCacheStore] keys). Voice, speed and language are not in it, so
 * any voice's audio of the same text matches. Each text is hashed first, so a newline in a sentence is safe.
 */
internal fun chapterTextHash(sentenceTexts: List<String>): String =
    sentenceTexts.joinToString("\n") { it.encodeUtf8().sha256().hex() }.encodeUtf8().sha256().hex()

/**
 * The one way to get a chapter's text hash for Dropbox, sender and receiver alike: the hash of the
 * texts [com.retro99.reader.ui.navigator.headlessChapterSentenceTexts] makes from the chapter's XHTML
 * (DOM grouping, splitSentences, whitespace collapse, TtsSentenceChunker.chunk). Playback runs the same
 * steps (ChapterSentenceExtractor, ReadAloudController chunk the extracted text) and keys audio by
 * those texts via TtsAudioCacheStore.key.
 */
internal fun dropboxChapterTextHash(xhtml: String): String =
    chapterTextHash(com.retro99.reader.ui.navigator.headlessChapterSentenceTexts(xhtml))

/** The identity of the audio's sentence keys, in order: what playback looks the audio up by. */
internal fun sentenceKeysHash(keys: List<String>): String =
    keys.joinToString("\n") { it.encodeUtf8().sha256().hex() }.encodeUtf8().sha256().hex()
