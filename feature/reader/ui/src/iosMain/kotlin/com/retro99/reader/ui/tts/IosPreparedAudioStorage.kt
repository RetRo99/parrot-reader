package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.reader.domain.tts.PreparedAudioStorageBreakdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single
import org.koin.mp.KoinPlatform

/** The Settings screen's view of the prepared store: on iPhone, the chapters downloaded from Parrot Cloud. */
@Single(binds = [PreparedAudioStorage::class])
class IosPreparedAudioStorage(
    private val prepared: TtsPreparedAudioStore,
    private val writes: TtsPreparedChapterWriteCoordinator,
) : PreparedAudioStorage {

    override suspend fun totalBytes(): Long = withContext(Dispatchers.IO) {
        runCatching { prepared.store.totalSize() }.getOrDefault(0L)
    }

    override suspend fun breakdown(): PreparedAudioStorageBreakdown = withContext(Dispatchers.IO) {
        runCatching { prepared.store.storageBreakdown() }.getOrElse { PreparedAudioStorageBreakdown(0, 0, 0) }
            .let { PreparedAudioStorageBreakdown(it.totalBytes, it.manualBytes, it.automaticBytes, it.overAutomaticBudget) }
    }

    override fun observeBreakdown(): Flow<PreparedAudioStorageBreakdown> = writes.changes.map { breakdown() }

    override suspend fun deleteAll() {
        withContext(Dispatchers.IO) { runCatching { writes.replaceAll { prepared.store.deleteAll() } } }
    }

    /**
     * Design decision 8. Failures are swallowed on purpose: the book is already gone, and
     * a book-detail screen that reported an error about audio nobody asked about would be
     * reporting the wrong thing.
     */
    override suspend fun deleteBook(libraryBookId: String) {
        // RA-42: its rows go and no run of the book is left writing into the folder that goes next.
        runCatching { queue()?.forgetBook(libraryBookId) }
        withContext(Dispatchers.IO) {
            runCatching { writes.replaceBook(libraryBookId) { prepared.store.deleteBook(libraryBookId) } }
        }
    }

    // Looked up when needed: the queue is built from the prepared store this class also wraps.
    private fun queue() = KoinPlatform.getKoinOrNull()?.getOrNull<TtsChapterAudioQueue>()

    /** Not swallowed here: the book rename logs a failure. */
    override suspend fun renameBook(fromId: String, intoId: String) {
        withContext(Dispatchers.IO) { writes.replaceBook(fromId) { prepared.store.renameBook(fromId, intoId) } }
    }

    override suspend fun stopPreparing(libraryBookId: String) {
        runCatching { queue()?.holdBook(libraryBookId) }
    }

    override suspend fun resumePreparing(libraryBookId: String) {
        runCatching { queue()?.keepBook(libraryBookId) }
    }
}
