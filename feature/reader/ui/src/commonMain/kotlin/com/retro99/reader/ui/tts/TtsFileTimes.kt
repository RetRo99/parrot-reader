package com.retro99.reader.ui.tts

import okio.Path

/** okio reads modification times but cannot set them; the one platform call the cache needs. */
internal expect fun Path.setLastModified(millis: Long): Boolean
