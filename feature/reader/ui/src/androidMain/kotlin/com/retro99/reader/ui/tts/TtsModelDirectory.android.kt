package com.retro99.reader.ui.tts

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import okio.Path
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single
actual class TtsModelDirectory(@Provided private val context: Context) {
    actual val path: Path get() = context.filesDir.toOkioPath()

    actual fun availableBytes(): Long = context.filesDir.usableSpace

    actual fun hardLink(source: Path, destination: Path): Boolean = try {
        Os.link(source.toString(), destination.toString())
        true
    } catch (error: ErrnoException) {
        false
    }
}
