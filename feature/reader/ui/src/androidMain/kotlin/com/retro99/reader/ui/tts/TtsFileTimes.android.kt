package com.retro99.reader.ui.tts

import okio.Path

internal actual fun Path.setLastModified(millis: Long): Boolean = toFile().setLastModified(millis)
