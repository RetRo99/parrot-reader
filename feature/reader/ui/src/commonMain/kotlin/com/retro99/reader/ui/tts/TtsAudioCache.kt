package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import org.koin.core.annotation.Single

@Single
class TtsAudioCache(private val cacheDirectory: TtsCacheDirectory) {

    /** All the file logic lives here; this class only knows where the directory is. */
    internal val store: TtsAudioCacheStore by lazy {
        TtsAudioCacheStore(
            directory = (cacheDirectory.path / TtsAudioCacheStore.CACHE_DIR_NAME).also { systemFileSystem.createDirectories(it) },
        )
    }
}
