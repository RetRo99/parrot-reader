package com.retro99.reader.data.source

import okio.FileSystem
import okio.Path.Companion.toPath

internal actual fun listTrackNames(folder: String): List<String> =
    FileSystem.SYSTEM.list(folder.toPath()).map { path -> path.name }
