package com.retro99.books.data

import com.retro99.base.file.sha256Hex
import com.retro99.base.file.sizeOrZero
import okio.FileSystem
import okio.Path.Companion.toPath

actual fun calculateFileContentHash(filePath: String): String = FileSystem.SYSTEM.sha256Hex(filePath.toPath())

internal actual fun fileSizeBytes(filePath: String): Long = FileSystem.SYSTEM.sizeOrZero(filePath.toPath())
