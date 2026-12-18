package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.annotation.Single
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.posix.link

// Application Support, not Caches: iOS may empty Caches under storage pressure. The tts-models
// folder is made here and kept out of iCloud backup: packs are large and can be downloaded again.
@Single
actual class TtsModelDirectory {
    actual val path: Path by lazy {
        val root = (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String).toPath()
        excludeFromBackup(root / TtsModelStore.MODELS_DIR_NAME)
        root
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun excludeFromBackup(directory: Path) {
        NSFileManager.defaultManager.createDirectoryAtPath(directory.toString(), true, null, null)
        val excluded = NSURL.fileURLWithPath(directory.toString())
            .setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null)
        if (!excluded) Logger.w(tag = "TtsModelDirectory") { "Could not exclude $directory from backup" }
    }

    // The app's home always exists and is on the same volume; Application Support may not yet.
    @OptIn(ExperimentalForeignApi::class)
    actual fun availableBytes(): Long =
        (NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)
            ?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L

    @OptIn(ExperimentalForeignApi::class)
    actual fun hardLink(source: Path, destination: Path): Boolean =
        link(source.toString(), destination.toString()) == 0
}
