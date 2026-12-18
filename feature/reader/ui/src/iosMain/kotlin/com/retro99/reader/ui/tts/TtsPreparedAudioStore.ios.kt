package com.retro99.reader.ui.tts

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import okio.FileSystem
import okio.Path
import org.koin.core.annotation.Single
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey

/**
 * Chapters prepared elsewhere and downloaded from Parrot Cloud, under
 * `Application Support/tts-prepared/` (Android: `filesDir/tts-prepared`). Not Caches: iOS may
 * empty Caches, and a chapter that vanished mid-listen stops the voice. Excluded from iCloud
 * backup, because Parrot Cloud already holds every one of them.
 */
@Single
actual class TtsPreparedAudioStore(private val directory: TtsModelDirectory) {
    internal val root: Path get() = directory.path / ROOT

    internal val store: TtsPreparedStore by lazy {
        excludeFromBackup(root)
        TtsPreparedStore(root, usableBytes = directory::availableBytes)
    }

    internal actual val files: TtsPreparedAudioFiles? get() = store

    internal companion object {
        const val ROOT = "tts-prepared"

        /** The mark is on the folder, so it covers every file in it. */
        @OptIn(ExperimentalForeignApi::class)
        fun excludeFromBackup(folder: Path) {
            FileSystem.SYSTEM.createDirectories(folder)
            NSURL.fileURLWithPath(folder.toString())
                .setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
        }

        @OptIn(ExperimentalForeignApi::class)
        fun isExcludedFromBackup(folder: Path): Boolean? = memScoped {
            val value = alloc<ObjCObjectVar<Any?>>()
            if (!NSURL.fileURLWithPath(folder.toString()).getResourceValue(value.ptr, forKey = NSURLIsExcludedFromBackupKey, error = null)) {
                return null
            }
            (value.value as? NSNumber)?.boolValue
        }
    }
}
