package com.retro99.books.data.audio

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.source
import kotlinx.io.RawSource

internal actual fun PlatformFile.openAudioSource(): RawSource = source()
