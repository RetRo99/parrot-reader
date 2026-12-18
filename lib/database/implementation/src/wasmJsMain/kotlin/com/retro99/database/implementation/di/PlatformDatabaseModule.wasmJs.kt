package com.retro99.database.implementation.di

import app.cash.sqldelight.db.SqlDriver
import com.retro99.analytics.api.Analytics
import com.retro99.database.api.DatabaseNameProvider
import com.retro99.database.implementation.DatabaseFileOps
import com.retro99.database.implementation.SafeDatabaseOpener
import com.retro99.database.implementation.SqlDriverFactory
import com.retro99.database.implementation.deleteBrowserDatabase
import com.retro99.database.implementation.openBrowserDriver
import com.retro99.database.implementation.setBrowserDatabaseAside
import com.retro99.preferences.api.Preferences
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Module
actual class PlatformDatabaseModule {
    // spike: one database per profile, saved in the browser (see BrowserSqlDriver.kt). Opened by
    // the shared rules, as on iPhone; "the file" is the saved bytes.
    @Single
    fun providesSqlDriverFactory(
        @Provided preferences: Preferences,
        @Provided analytics: Analytics,
    ): SqlDriverFactory = object : SqlDriverFactory {
        private val opener = SafeDatabaseOpener(preferences, analytics)

        override fun createDriver(userId: String): SqlDriver {
            val name = DatabaseNameProvider.buildDatabaseName(userId)
            return opener.open(userId, object : DatabaseFileOps {
                override fun createDriver(): SqlDriver = openBrowserDriver(name)
                override fun preserveDatabaseFile(): String? = setBrowserDatabaseAside(name)
            })
        }

        // Safe against other tabs: only the tab holding the "parrot-app" Web Lock (Main.kt) opens
        // databases, and it closed this one first. Checked in web/tools/db-journal-check.mjs.
        override fun deleteUserDatabase(userId: String): Boolean {
            deleteBrowserDatabase(DatabaseNameProvider.buildDatabaseName(userId))
            return true
        }
    }
}
