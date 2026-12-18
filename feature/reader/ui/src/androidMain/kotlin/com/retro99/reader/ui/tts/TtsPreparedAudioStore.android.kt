package com.retro99.reader.ui.tts

import android.content.Context
import java.io.File
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** App-owned files, deliberately separate from the disposable sentence cache. */
@Single
actual class TtsPreparedAudioStore(@Provided private val context: Context) {
    internal val store: TtsPreparedStore by lazy {
        val root = File(context.filesDir, "tts-prepared")
        TtsPreparedStore(root.toOkioPath(), usableBytes = { root.usableSpace })
    }

    internal actual val files: TtsPreparedAudioFiles? get() = store
}
