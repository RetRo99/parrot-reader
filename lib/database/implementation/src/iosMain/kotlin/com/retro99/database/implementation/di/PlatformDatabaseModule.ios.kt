@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.retro99.database.implementation.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.database.api.DatabaseNameProvider
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DATABASE_SIDE_FILES
import com.retro99.database.implementation.DatabaseFileOps
import com.retro99.database.implementation.SafeDatabaseOpener
import com.retro99.database.implementation.isDatabaseFileOf
import com.retro99.database.implementation.SqlDriverFactory
import com.retro99.preferences.api.Preferences
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import platform.Foundation.NSFileManager
import platform.Foundation.NSLibraryDirectory
import platform.Foundation.NSUserDomainMask

/**
 * iOS implementation of platform-specific Database module.
 * Provides SqlDriverFactory for creating per-user database drivers.
 */
@Module
actual class PlatformDatabaseModule {

    @Single
    fun providesSqlDriverFactory(
        @Provided preferences: Preferences,
        @Provided analytics: Analytics,
    ): SqlDriverFactory {
        return IosSqlDriverFactory(preferences, analytics)
    }
}

private class IosSqlDriverFactory(
    preferences: Preferences,
    private val analytics: Analytics,
) : SqlDriverFactory {
    private val opener = SafeDatabaseOpener(preferences, analytics)

    override fun createDriver(userId: String): SqlDriver {
        val databaseName = DatabaseNameProvider.buildDatabaseName(userId)
        return opener.open(userId, object : DatabaseFileOps {
            override fun createDriver(): SqlDriver = NativeSqliteDriver(
                schema = AppDatabase.Schema,
                name = databaseName,
            )

            override fun preserveDatabaseFile(): String? =
                this@IosSqlDriverFactory.preserveDatabaseFile(databaseName)
        })
    }

    override fun deleteUserDatabase(userId: String): Boolean {
        val databaseName = DatabaseNameProvider.buildDatabaseName(userId)
        return deleteDatabaseFile(databaseName)
    }

    private fun deleteDatabaseFile(databaseName: String): Boolean {
        val fileManager = NSFileManager.defaultManager
        val libraryPaths = fileManager.URLsForDirectory(
            NSLibraryDirectory,
            NSUserDomainMask,
        )
        val libraryUrl = libraryPaths.firstOrNull() ?: return true

        @Suppress("UNCHECKED_CAST")
        val libraryPath = (libraryUrl as platform.Foundation.NSURL).path ?: return true
        // The database, its side files (iPhone uses WAL) and any copies moved aside.
        val names = fileManager.contentsOfDirectoryAtPath(libraryPath, null)
            ?.mapNotNull { it as? String }
            .orEmpty()
            .filter { name -> isDatabaseFileOf(databaseName, name) }
        // Try every file (map, not all: all stops at the first failure), then report any failure.
        return names.map { name ->
            runCatching { check(fileManager.removeItemAtPath("$libraryPath/$name", null)) }
                .onFailure { e ->
                    // Don't log full path for privacy - only log database name
                    analytics.logException(e, DiagnosticContext(operation = "delete_database_file", outcome = "failed"))
                }
                .isSuccess
        }.all { removed -> removed }
    }

    private fun preserveDatabaseFile(databaseName: String): String? {
        val fileManager = NSFileManager.defaultManager
        val libraryPaths = fileManager.URLsForDirectory(NSLibraryDirectory, NSUserDomainMask)
        val libraryUrl = libraryPaths.firstOrNull() ?: return null

        @Suppress("UNCHECKED_CAST")
        val libraryPath = (libraryUrl as platform.Foundation.NSURL).path ?: return null
        val dbPath = "$libraryPath/$databaseName"
        if (!fileManager.fileExistsAtPath(dbPath)) return null

        val stamp = kotlin.time.Clock.System.now().toEpochMilliseconds().toString().padStart(13, '0')
        val asidePath = "$dbPath.recovery-$stamp"
        check(fileManager.moveItemAtPath(dbPath, asidePath, null)) {
            "Could not preserve database $databaseName"
        }
        // The last commits may be only in the -wal (iPhone uses WAL): it goes with the copy.
        for (suffix in DATABASE_SIDE_FILES) {
            if (fileManager.fileExistsAtPath(dbPath + suffix)) {
                check(fileManager.moveItemAtPath(dbPath + suffix, asidePath + suffix, null)) {
                    "Could not preserve database $databaseName"
                }
            }
        }
        val prefix = "$databaseName.recovery-"
        val asideNames = fileManager.contentsOfDirectoryAtPath(libraryPath, null)
            ?.mapNotNull { it as? String }
            .orEmpty()
            .filter { name -> name.startsWith(prefix) && DATABASE_SIDE_FILES.none { name.endsWith(it) } }
            .sortedDescending()
        asideNames.drop(3).forEach { oldName ->
            check(fileManager.removeItemAtPath("$libraryPath/$oldName", null)) {
                "Could not prune preserved database $databaseName"
            }
            DATABASE_SIDE_FILES.forEach { fileManager.removeItemAtPath("$libraryPath/$oldName$it", null) }
        }
        return asidePath
    }
}
