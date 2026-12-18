package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey

/** The files SQLite keeps next to a database; a database moved aside takes them along. */
internal val DATABASE_SIDE_FILES = listOf("-journal", "-wal", "-shm")

/** [fileName] is [databaseName], one of its side files, or a copy of it moved aside: what goes when its profile does. */
internal fun isDatabaseFileOf(databaseName: String, fileName: String): Boolean =
    fileName == databaseName ||
        DATABASE_SIDE_FILES.any { suffix -> fileName == databaseName + suffix } ||
        fileName.startsWith("$databaseName.recovery-")

internal interface DatabaseFileOps {
    fun createDriver(): SqlDriver
    fun preserveDatabaseFile(): String?
}

internal class SafeDatabaseOpener(
    private val preferences: Preferences,
    private val analytics: Analytics,
) {
    /** Records the version only after the driver has successfully opened and migrated. */
    fun open(userId: String, fileOps: DatabaseFileOps): SqlDriver {
        val versionKey = PreferencesKey.UserScoped(userId, "DatabaseSchemaVersion")
        val currentVersion = AppDatabase.Schema.version
        val action = decideDatabaseOpenAction(preferences.getLong(versionKey), currentVersion)
        if (action == DatabaseOpenAction.Recreate) {
            preserveDatabase(fileOps, reasonCode = "schema_not_supported")
        }

        val driver = try {
            createAndOpen(fileOps)
        } catch (exception: Exception) {
            val aside = fileOps.preserveDatabaseFile()
            analytics.logException(
                exception,
                DiagnosticContext(
                    operation = "open_database",
                    outcome = if (aside == null) "no_file_to_preserve" else "moved_aside",
                ),
            )
            createAndOpen(fileOps)
        }
        try {
            preferences.putLong(versionKey, currentVersion)
        } catch (exception: Exception) {
            closeAfterFailure(driver)
            throw exception
        }
        return driver
    }

    private fun preserveDatabase(fileOps: DatabaseFileOps, reasonCode: String) {
        fileOps.preserveDatabaseFile()?.let {
            analytics.logException(IllegalStateException("Database moved aside"),
                DiagnosticContext(operation = "open_database", outcome = "moved_aside", reasonCode = reasonCode),
            )
        }
    }

    private fun createAndOpen(fileOps: DatabaseFileOps): SqlDriver {
        val driver = fileOps.createDriver()
        try {
            // Android opens lazily; this triggers onCreate/onUpgrade before recording the version.
            driver.executeQuery(
                identifier = null,
                sql = "SELECT 1",
                mapper = { cursor ->
                    check(cursor.next().value) { "Database open returned no row" }
                    QueryResult.Unit
                },
                parameters = 0,
            ).value
        } catch (exception: Exception) {
            closeAfterFailure(driver)
            throw exception
        }
        return driver
    }

    private fun closeAfterFailure(driver: SqlDriver) {
        // A close failure must not hide the original migration/open failure or prevent recovery.
        runCatching { driver.close() }
    }
}
