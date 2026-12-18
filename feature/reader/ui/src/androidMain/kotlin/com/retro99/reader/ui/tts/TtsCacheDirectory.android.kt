package com.retro99.reader.ui.tts

import android.content.Context
import okio.Path
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single
actual class TtsCacheDirectory(@Provided private val context: Context) {
    actual val path: Path get() = context.cacheDir.toOkioPath()
}
