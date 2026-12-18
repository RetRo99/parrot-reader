package com.retro99.books.data

import com.github.michaelbull.result.map
import com.retro99.base.result.AppResult
import com.retro99.books.data.source.ImportedAudioTrack
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.StagedAudiobookImportManager
import com.retro99.books.domain.StagedTrackFingerprint
import com.retro99.database.api.library.DeviceFileEntity
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [StagedAudiobookImportManager::class])
internal class StagedAudiobookImportManagerImpl(
    @Provided private val importer: StagedAudiobookImporter,
) : StagedAudiobookImportManager {
    override suspend fun importStagedAudiobook(path: String, extension: String, title: String): AppResult<ImportedBookFile> =
        importer.importStagedTracks(
            listOf(StagedAudioTrack(path, extension)),
            AudiobookMetadata(title = title, author = null, origin = DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD),
        ).map { ImportedBookFile(it.libraryBookId, "audiobook", alreadyOnShelf = !it.isNewBook) }

    override suspend fun importStagedAudiobookTracks(paths: List<String>, title: String): AppResult<ImportedBookFile> =
        importer.importStagedTracks(
            paths.map { StagedAudioTrack(it, it.substringAfterLast('.')) },
            AudiobookMetadata(title = title, author = null, origin = DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD),
        ).map { ImportedBookFile(it.libraryBookId, "audiobook", alreadyOnShelf = !it.isNewBook) }

    override fun contentHashOf(tracks: List<StagedTrackFingerprint>): String =
        trackListHash(tracks.map { ImportedAudioTrack(stagedPath = "", extension = it.extension.lowercase(), sizeBytes = it.sizeBytes, contentHash = it.sha256) })

    override suspend fun findAudiobookOnDevice(contentHash: String): String? = importer.findOnDevice(contentHash)
}
