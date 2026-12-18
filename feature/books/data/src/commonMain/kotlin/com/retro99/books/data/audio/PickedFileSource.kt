package com.retro99.books.data.audio

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.io.RawSource

/** The picked file's bytes as a stream, read once from the start (a content URI cannot be seeked). */
internal expect fun PlatformFile.openAudioSource(): RawSource
