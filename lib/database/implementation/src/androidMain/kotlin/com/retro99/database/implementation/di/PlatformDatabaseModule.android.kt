package com.retro99.database.implementation.di

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.retro99.analytics.api.Analytics
import com.retro99.database.api.DatabaseNameProvider
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DATABASE_SIDE_FILES
import com.retro99.database.implementation.DatabaseFileOps
import com.retro99.database.implementation.SafeDatabaseOpener
import com.retro99.database.implementation.isDatabaseFileOf
import com.retro99.database.implementation.SqlDriverFactory
import com.retro99.preferences.api.Preferences
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Android implementation of platform-specific Database module.
 * Provides SqlDriverFactory for creating per-user database drivers.
 *
 * Context is automatically provided by Koin when using androidContext(this) in Koin initialization.
 */
@Module
actual class PlatformDatabaseModule {

    @Single
    fun providesSqlDriverFactory(
        context: Context,
        @Provided preferences: Preferences,
        @Provided analytics: Analytics,
    ): SqlDriverFactory {
        return AndroidSqlDriverFactory(context, preferences, analytics)
    }
}

private class AndroidSqlDriverFactory(
    private val context: Context,
    preferences: Preferences,
    analytics: Analytics,
) : SqlDriverFactory {
    private val opener = SafeDatabaseOpener(preferences, analytics)

    override fun createDriver(userId: String): SqlDriver {
        val databaseName = DatabaseNameProvider.buildDatabaseName(userId)
        return opener.open(userId, object : DatabaseFileOps {
            override fun createDriver(): SqlDriver = AndroidSqliteDriver(
                schema = AppDatabase.Schema,
                context = context,
                name = databaseName,
                // Recap excerpts are uncapped; the 2 MB default window would
                // make a long session's row unreadable on Android.
                windowSizeBytes = CURSOR_WINDOW_BYTES,
            )

            override fun preserveDatabaseFile(): String? = moveDatabaseAside(context.getDatabasePath(databaseName))
        })
    }

    override fun deleteUserDatabase(userId: String): Boolean {
        val databaseName = DatabaseNameProvider.buildDatabaseName(userId)
        val database = context.getDatabasePath(databaseName)
        // deleteDatabase takes SQLite's side files; copies moved aside go too.
        context.deleteDatabase(databaseName)
        return database.parentFile?.listFiles { file -> isDatabaseFileOf(databaseName, file.name) }
            .orEmpty()
            .map { file -> file.delete() }
            .all { deleted -> deleted }
    }
}

/**
 * Moves [database] aside under a time stamp, with its side files: the last commits may be only in
 * its -wal. Keeps the newest three moved-aside copies.
 */
internal fun moveDatabaseAside(database: File): String? {
    val databaseName = database.name
    if (!database.exists()) return null
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())
    val aside = database.resolveSibling("$databaseName.recovery-$stamp")
    check(database.renameTo(aside)) { "Could not preserve database $databaseName" }
    for (suffix in DATABASE_SIDE_FILES) {
        val side = database.resolveSibling(databaseName + suffix)
        if (side.exists()) check(side.renameTo(aside.resolveSibling(aside.name + suffix))) { "Could not preserve database $databaseName" }
    }
    aside.parentFile?.listFiles { file ->
        file.name.startsWith("$databaseName.recovery-") && DATABASE_SIDE_FILES.none { file.name.endsWith(it) }
    }.orEmpty().sortedByDescending { it.name }.drop(3).forEach { old ->
        check(old.delete()) { "Could not prune preserved database $databaseName" }
        DATABASE_SIDE_FILES.forEach { old.resolveSibling(old.name + it).delete() }
    }
    return aside.absolutePath
}

// ~15M chars of read text; memory is only used as a row fills it.
private const val CURSOR_WINDOW_BYTES = 16L * 1024 * 1024
