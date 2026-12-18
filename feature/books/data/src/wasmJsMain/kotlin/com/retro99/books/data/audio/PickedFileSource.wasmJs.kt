package com.retro99.books.data.audio

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.io.RawSource

internal actual fun PlatformFile.openAudioSource(): RawSource =
    throw UnsupportedOperationException("The web app does not keep local audiobooks")
