package com.retro99.cloudaccount.data

import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.usecase.RemoveBookFileDownloadUseCase
import com.retro99.cloudaccount.domain.SignOutLibraryPreview
import com.retro99.cloudaccount.domain.SignOutLibraryRepository
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [SignOutLibraryRepository::class])
class SignOutLibraryDataRepository(
    @Provided private val deviceFiles: DeviceFilesDatabase,
    @Provided private val cloudFiles: CloudFilesDatabase,
    @Provided private val removeDownload: RemoveBookFileDownloadUseCase,
) : SignOutLibraryRepository {
    override suspend fun preview(keepEbooks: Boolean): SignOutLibraryPreview {
        val (safe, kept) = split(keepEbooks)
        return SignOutLibraryPreview(removableCopies = safe.size, keptCopies = kept.size)
    }

    override suspend fun removeCopiesSafeInCloud(keepEbooks: Boolean): Int {
        val (safe, _) = split(keepEbooks)
        // The existing "remove download", but only if the copy still matches what was checked.
        return safe.count { file ->
            removeDownload.ifUnchanged(PARROT_CLOUD_SERVER_ID, file.libraryBookId, file.mediaType, file.contentHash.orEmpty())
        }
    }

    private suspend fun split(keepEbooks: Boolean): Pair<List<DeviceFileEntity>, List<DeviceFileEntity>> =
        splitCopiesBySafety(
            deviceFiles.observeAllDeviceFiles().first(),
            cloudFiles.observeFileStates().first(),
            ebookRemovalForgetsPreparedAudio = keepEbooks,
        )
}

/**
 * A device copy is safe only when Parrot Cloud has an available single file of the same book and type
 * with the same hash. Audiobook folders and copies without a hash are never safe.
 * shortcut: audiobooks always stay, lift when folder removal is checked.
 */
internal fun splitCopiesBySafety(
    device: List<DeviceFileEntity>,
    cloud: List<CloudBookFileEntity>,
    ebookRemovalForgetsPreparedAudio: Boolean = false,
): Pair<List<DeviceFileEntity>, List<DeviceFileEntity>> = device.partition { file ->
    file.mediaType != AUDIOBOOK_MEDIA_TYPE && file.contentHash != null &&
        // The web drops a book's prepared audio with its EPUB, and whether that audio is in the cloud is not known here.
        !(ebookRemovalForgetsPreparedAudio && file.mediaType == EBOOK_MEDIA_TYPE) && cloud.any { remote ->
        remote.libraryBookId == file.libraryBookId &&
            remote.mediaType.equals(file.mediaType, ignoreCase = true) &&
            remote.relativePath.isEmpty() &&
            remote.status == "available" &&
            remote.contentHash == file.contentHash &&
            remote.contentHashAlgorithm == file.contentHashAlgorithm
    }
}

private const val AUDIOBOOK_MEDIA_TYPE = "audiobook"
private const val EBOOK_MEDIA_TYPE = "ebook"
