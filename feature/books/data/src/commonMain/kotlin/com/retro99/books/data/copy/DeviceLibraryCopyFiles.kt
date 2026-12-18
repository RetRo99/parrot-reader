package com.retro99.books.data.copy

import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.copy.LibraryCopyFiles
import com.retro99.database.api.library.DeviceFilesDatabase
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** A library book's device file, when its row names a file that is still there. */
@Single(binds = [LibraryCopyFiles::class])
class DeviceLibraryCopyFiles(
    @Provided private val deviceFiles: DeviceFilesDatabase,
    private val files: BookFileTransferFileStore,
) : LibraryCopyFiles {
    override suspend fun deviceFile(libraryBookId: String, mediaType: String): String? =
        deviceFiles.getDeviceFile(libraryBookId, mediaType)?.filePath?.takeIf { path -> files.exists(path) }
}
