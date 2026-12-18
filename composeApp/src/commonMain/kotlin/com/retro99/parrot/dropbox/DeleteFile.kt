package com.retro99.parrot.dropbox

import com.retro99.books.data.transfer.BookFileTransferFileStore

/** Deletes a file if it exists. On web a "file" is a path in the browser's book store, which this forgets. */
internal expect suspend fun deleteFile(path: String)

/** Keeps a cover picture read from Dropbox and returns where it is: a file on the phones, an address in the browser's book store on web. */
internal expect suspend fun keepCoverPicture(covers: BookFileTransferFileStore, bookUuid: String, bytes: ByteArray): String
