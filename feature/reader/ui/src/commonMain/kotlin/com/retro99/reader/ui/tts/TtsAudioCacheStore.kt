package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.ByteString.Companion.encodeUtf8
import okio.IOException
import okio.Path

/**
 * The sentence audio cache's file logic, with no Android dependency: the directory and the
 * clock are given to it, so a host test can drive it. [TtsAudioCache] is the platform-side
 * shell that finds the directory and delegates here.
 */
internal class TtsAudioCacheStore(
    private val directory: Path,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    private val lock = SynchronizedObject()
    private var storesSinceTrim = 0
    private val pins = mutableMapOf<String, Int>()

    fun key(
        voiceId: String,
        modelVersion: String?,
        rate: Float,
        pitch: Float,
        text: String,
        /** RA-62: from [supertonicKeyLanguage]; null hashes exactly the key made before. */
        language: String? = null,
    ): String = sha256(
        // U+0000 cannot appear in book text (XML 1.0 forbids it), so no text can end like a language.
        "$voiceId|${modelVersion.orEmpty()}|${rate.rounded()}|${pitch.rounded()}|$text" + language?.let { "\u0000$it" }.orEmpty(),
    )

    fun fileFor(key: String): Path = directory / "$key$FILE_EXTENSION"

    fun get(key: String): Path? = synchronized(lock) {
        val file = fileFor(key)
        if (!file.existsNonEmpty()) return null
        file.setLastModified(now())
        return file
    }

    fun onStored(file: Path): Unit = synchronized(lock) {
        if (!file.existsNonEmpty()) return
        file.setLastModified(now())
        // Throttled: a full directory scan + sort on every stored sentence is
        // measurable per-sentence overhead.
        storesSinceTrim++
        if (storesSinceTrim >= STORES_PER_TRIM) {
            storesSinceTrim = 0
            trim()
        }
    }

    fun durationMs(file: Path): Long? {
        val length = systemFileSystem.metadataOrNull(file)?.takeIf { it.isRegularFile }?.size ?: 0L
        if (length <= WAV_HEADER_BYTES) return null

        // Parsed from the canonical PCM WAV header written at synthesis time:
        // duration = data bytes / byte rate. Avoids MediaMetadataRetriever, which is
        // far too expensive to run per sentence.
        return try {
            val header = systemFileSystem.read(file) {
                if (!request(WAV_HEADER_BYTES.toLong())) return null
                readByteArray(WAV_HEADER_BYTES.toLong())
            }
            val isWave = header[8] == 'W'.code.toByte() &&
                    header[9] == 'A'.code.toByte() &&
                    header[10] == 'V'.code.toByte() &&
                    header[11] == 'E'.code.toByte()
            if (!isWave) return null
            val byteRate = (header[28].toLong() and 0xFF) or
                    ((header[29].toLong() and 0xFF) shl 8) or
                    ((header[30].toLong() and 0xFF) shl 16) or
                    ((header[31].toLong() and 0xFF) shl 24)
            if (byteRate <= 0L) return null
            ((length - WAV_HEADER_BYTES) * 1000L) / byteRate
        } catch (_: Exception) {
            null
        }
    }

    /** True for a WAV of only zero samples. Stops at the first sound, so real audio costs a few bytes. */
    fun isSilent(file: Path): Boolean = try {
        systemFileSystem.read(file) {
            skip(WAV_HEADER_BYTES.toLong())
            while (!exhausted()) if (readByte() != 0.toByte()) return false
            true
        }
    } catch (_: IOException) {
        false
    }

    fun pin(file: Path): Unit = synchronized(lock) {
        require(file.isNonEmptyFile())
        val path = file.canonicalOrMissing().toString()
        pins[path] = (pins[path] ?: 0) + 1
    }

    fun unpin(file: Path): Unit = synchronized(lock) {
        val path = file.canonicalOrMissing().toString()
        val owners = pins[path] ?: return
        if (owners == 1) {
            pins.remove(path)
            // A recent WAV still cannot be evicted. Let the scheduled trim check the rest.
            val modifiedAt = systemFileSystem.metadataOrNull(file)?.lastModifiedAtMillis ?: return
            if (modifiedAt < now() - RECENTLY_USED_WINDOW_MS) trim()
        } else {
            pins[path] = owners - 1
        }
    }

    fun clear(): Unit = synchronized(lock) {
        systemFileSystem.listOrNull(directory)
            ?.filterNot { file -> file.canonicalOrMissing().toString() in pins }
            ?.forEach { file -> file.deleteQuietly() }
    }

    fun trim(maxBytes: Long = MAX_CACHE_BYTES): Unit = synchronized(lock) {
        val files = systemFileSystem.listOrNull(directory) ?: return
        val metadata = files.associateWith { file -> systemFileSystem.metadataOrNull(file) }
        val sizes = metadata.mapValues { (_, entry) -> entry?.size ?: 0L }
        val lastModified = metadata.mapValues { (_, entry) -> entry?.lastModifiedAtMillis ?: 0L }
        var total = sizes.values.sum()
        if (total <= maxBytes) return

        // TTS-F12: a file touched a moment ago is one a live playlist is about to play, and
        // deleting it stops narration with a player error. Going over the limit for a while
        // is the cheaper outcome, so recently used audio is never evicted.
        val keepAfterMs = now() - RECENTLY_USED_WINDOW_MS
        val oldestFirst = files
            .filter { file -> file.canonicalOrMissing().toString() !in pins && lastModified.getValue(file) < keepAfterMs }
            .sortedBy { file -> lastModified.getValue(file) }
        for (file in oldestFirst) {
            if (total <= maxBytes) break
            val size = sizes.getValue(file)
            if (file.deleteQuietly()) total -= size
        }
    }

    private fun sha256(value: String): String = value.encodeUtf8().sha256().hex()

    private fun Float.rounded(): Int = (this * 100f).toInt()

    internal companion object {
        const val CACHE_DIR_NAME = "tts"
        const val FILE_EXTENSION = ".wav"
        const val MAX_CACHE_BYTES = 128L * 1024L * 1024L
        const val WAV_HEADER_BYTES = 44
        const val STORES_PER_TRIM = 10

        /** How recently a file must have been used to be safe from eviction. */
        const val RECENTLY_USED_WINDOW_MS = 10L * 60L * 1000L
    }
}
