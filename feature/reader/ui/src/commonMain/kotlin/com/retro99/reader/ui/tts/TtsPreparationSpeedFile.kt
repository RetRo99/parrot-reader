package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.FileSystem
import okio.Path

/** Where a generated sentence's measurement goes. */
internal fun interface TtsPreparationSpeedLog {
    fun record(voiceId: String?, sample: TtsPreparationSample)
}

/**
 * The device's own preparation speed, in one small file of its own. Deliberately not in any
 * chapter's `manifest.json`: that format is checked by the cloud archive and does not change.
 */
internal class TtsPreparationSpeedFile(
    private val file: Path,
    private val fileSystem: FileSystem = systemFileSystem,
) : TtsPreparationSpeedLog {
    private val lock = SynchronizedObject()
    private var cached: TtsPreparationSpeedRecord? = null

    /** A missing or unreadable file is an empty record, so the fixed figures are used. */
    fun read(): TtsPreparationSpeedRecord = synchronized(lock) { readHeld() }

    private fun readHeld(): TtsPreparationSpeedRecord =
        cached ?: decodePreparationSpeedRecord(
            runCatching {
                file.takeIf { fileSystem.metadataOrNull(it)?.isRegularFile == true }
                    ?.let { fileSystem.read(it) { readUtf8() } }
            }.getOrNull(),
        ).also { record -> cached = record }

    override fun record(voiceId: String?, sample: TtsPreparationSample): Unit = synchronized(lock) {
        val updated = readHeld().with(voiceId, sample)
        cached = updated
        // An estimate is all this feeds: a write that fails costs nothing but the measurement.
        runCatching {
            val staging = file.parent!! / "${file.name}.part"
            fileSystem.write(staging) { writeUtf8(encodePreparationSpeedRecord(updated)) }
            fileSystem.atomicMove(staging, file)
        }
    }
}
