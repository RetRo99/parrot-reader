package com.retro99.reader.ui.tts

import okio.Path

/** Flushes [directory]'s entries to storage, so a file created or moved in it survives a power loss. */
internal expect fun flushDirectory(directory: Path)
