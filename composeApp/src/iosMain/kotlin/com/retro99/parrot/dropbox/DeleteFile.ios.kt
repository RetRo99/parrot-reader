package com.retro99.parrot.dropbox

import com.retro99.books.data.transfer.BookFileTransferFileStore
import okio.FileSystem
import okio.Path.Companion.toPath

internal actual suspend fun deleteFile(path: String) {
    FileSystem.SYSTEM.delete(path.toPath(), mustExist = false)
}

internal actual suspend fun keepCoverPicture(covers: BookFileTransferFileStore, bookUuid: String, bytes: ByteArray): String =
    covers.writeCover(bookUuid, bytes)
