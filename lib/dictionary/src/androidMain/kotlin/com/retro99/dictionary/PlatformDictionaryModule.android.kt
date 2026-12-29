package com.retro99.dictionary

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.retro99.base.file.systemFileSystem
import com.retro99.dictionary.resources.Res
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.source
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File
import java.io.InputStream

internal fun installBundledFromAsset(
    uri: String,
    destination: String,
    size: Long,
    sha256: String,
    openAsset: (String) -> InputStream,
    fs: FileSystem = systemFileSystem,
): Boolean {
    val assetPath = androidAssetPath(uri) ?: return false
    openAsset(assetPath).source().use { source ->
        streamVerifiedFile(source, destination.toPath(), size, sha256, fs)
    }
    return true
}

@Module
actual class PlatformDictionaryModule {
    @Single
    fun platform(@Provided context: Context): DictionaryPlatform = object : DictionaryPlatform {
        override val packRoot = File(context.filesDir, "packs").absolutePath
        override fun availableBytes() = context.filesDir.usableSpace
        override fun open(path: String): SqlDriver = AndroidSqliteDriver(DictionaryDatabase.Schema, context, path)
        override suspend fun installBundled(path: String, size: Long, sha256: String): Boolean =
            installBundledFromAsset(
                uri = Res.getUri("files/english.sqlite"),
                destination = path,
                size = size,
                sha256 = sha256,
                openAsset = context.assets::open,
            )
    }
}
