package com.retro99.database.implementation.dao.library

import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.library.KeptServerBook
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.flow.Flow

internal class LibraryBooksDatabaseImpl(
    private val dao: LibraryBooksSqlDelightDao,
) : LibraryBooksDatabase, DeviceFilesDatabase, LibraryBookMergeDatabase, LibraryAudioTracksDatabase {
    override suspend fun upsertLibraryBook(book: LibraryBookEntity) = dao.upsertLibraryBook(book)

    override suspend fun libraryBookExists(libraryBookId: String): Boolean =
        dao.getLibraryBookById(libraryBookId) != null

    override fun observeLibraryBooks(): Flow<List<LibraryBookEntity>> = dao.observeLibraryBooks()

    override suspend fun getLibraryBookById(libraryBookId: String) =
        dao.getLibraryBookById(libraryBookId)

    override suspend fun findLibraryBookBySourceHash(algorithm: String, hash: String) =
        dao.findLibraryBookBySourceHash(algorithm, hash)

    override suspend fun countLibraryBooksWithDeviceFiles(): Int =
        dao.countLibraryBooksWithDeviceFiles()

    override suspend fun updateLastOpenedAt(libraryBookId: String, lastOpenedAt: String) {
        dao.updateLastOpenedAt(libraryBookId, lastOpenedAt)
    }

    override suspend fun insertImportedBook(
        book: LibraryBookEntity,
        file: DeviceFileEntity,
        outboxEntry: SyncOutboxEntry,
    ) = dao.insertImportedBook(book, file, outboxEntry)

    override suspend fun deleteBookFromDevice(libraryBookId: String) =
        dao.deleteBookFromDevice(libraryBookId)

    override suspend fun keepServerBook(kept: KeptServerBook) = dao.keepServerBook(kept)

    override fun observeAllDeviceFiles(): Flow<List<DeviceFileEntity>> = dao.observeAllDeviceFiles()

    override suspend fun getDeviceFiles(libraryBookId: String) = dao.getDeviceFiles(libraryBookId)

    override suspend fun getDeviceFile(libraryBookId: String, mediaType: String) =
        dao.getDeviceFile(libraryBookId, mediaType)

    override suspend fun findByContentHash(algorithm: String, hash: String) =
        dao.findDeviceFileByHash(algorithm, hash)

    override suspend fun upsertDeviceFile(file: DeviceFileEntity) = dao.upsertDeviceFile(file)

    override suspend fun deleteDeviceFile(libraryBookId: String, mediaType: String) {
        dao.deleteDeviceFile(libraryBookId, mediaType)
    }

    override suspend fun setOriginForBook(libraryBookId: String, origin: String) {
        dao.setOriginForBook(libraryBookId, origin)
    }

    override suspend fun mergeLibraryBook(fromId: String, intoId: String): List<String> =
        dao.mergeLibraryBook(fromId, intoId)

    override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> =
        dao.renameLibraryBook(fromId, intoId, firstUpsert)

    override fun observeAllTracks(): Flow<List<LibraryAudioTrackEntity>> = dao.observeAllTracks()

    override suspend fun getTracks(libraryBookId: String) = dao.getTracks(libraryBookId)

    override suspend fun setTrackDuration(libraryBookId: String, trackIndex: Int, durationMs: Long) {
        dao.setTrackDuration(libraryBookId, trackIndex, durationMs)
    }

    override suspend fun insertImportedAudiobook(
        book: LibraryBookEntity,
        file: DeviceFileEntity,
        tracks: List<LibraryAudioTrackEntity>,
        outboxEntry: SyncOutboxEntry,
    ) = dao.insertImportedAudiobook(book, file, tracks, outboxEntry)

    override suspend fun attachAudiobook(file: DeviceFileEntity, tracks: List<LibraryAudioTrackEntity>) {
        dao.attachAudiobook(file, tracks)
    }
}
