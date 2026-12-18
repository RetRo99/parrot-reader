package com.retro99.reader.ui.tts

import java.io.File
import okio.Path

// java.io.File views of okio paths for the Android-only tests.
internal val Path.parentFile: File? get() = parent?.toFile()
internal val Path.isFile: Boolean get() = toFile().isFile
