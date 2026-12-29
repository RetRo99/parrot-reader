@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.retro99.dictionary

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.JournalMode
import com.retro99.base.file.systemFileSystem
import com.retro99.dictionary.resources.Res
import okio.Path.Companion.toPath
import okio.use
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import platform.Foundation.NSFileManager
import platform.Foundation.NSLibraryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber

@Module
actual class PlatformDictionaryModule {
    @Single
    fun platform(): DictionaryPlatform = object : DictionaryPlatform {
        private val library = (NSFileManager.defaultManager.URLsForDirectory(NSLibraryDirectory, NSUserDomainMask).first() as NSURL).path!!
        override val packRoot = "$library/packs"
        override fun availableBytes(): Long = (NSFileManager.defaultManager.attributesOfFileSystemForPath(library, null)
            ?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0
        override fun open(path: String): SqlDriver = NativeSqliteDriver(
            DictionaryDatabase.Schema, name = path.substringAfterLast('/'),
            onConfiguration = { config -> config.copy(journalMode = JournalMode.DELETE,
                extendedConfig = config.extendedConfig.copy(basePath = path.substringBeforeLast('/'))) },
        )
        override suspend fun installBundled(path: String, size: Long, sha256: String): Boolean {
            val bundlePath = NSURL.URLWithString(Res.getUri("files/english.sqlite"))?.path?.toPath() ?: return false
            if (!systemFileSystem.exists(bundlePath)) return false
            systemFileSystem.source(bundlePath).use { source ->
                streamVerifiedFile(source, path.toPath(), size, sha256)
            }
            return true
        }
    }
}
