package com.retro99.books.data.copy

/** Makes a file the network client just downloaded readable by the library import. */
internal expect suspend fun finishDownloadedFile(path: String)
