package com.retro99.database.implementation

/**
 * First migratable schema: the schema at commit 1df302ab. Older installs reset once.
 *
 * Every .sq schema change needs a new N.sqm and passing MigrationChainTest and verifyMigrations.
 * Never edit the immutable 28.db baseline to make a migration pass.
 */
internal const val MIN_MIGRATABLE_SCHEMA_VERSION = 28L

internal enum class DatabaseOpenAction {
    Open,
    Recreate,
}

internal fun decideDatabaseOpenAction(
    storedVersion: Long,
    currentVersion: Long,
    minMigratableVersion: Long = MIN_MIGRATABLE_SCHEMA_VERSION,
): DatabaseOpenAction = when {
    // SQLDelight reads PRAGMA user_version and chooses create/migrate on the normal open path.
    storedVersion == 0L -> DatabaseOpenAction.Open
    storedVersion < minMigratableVersion -> DatabaseOpenAction.Recreate
    storedVersion > currentVersion -> DatabaseOpenAction.Recreate
    else -> DatabaseOpenAction.Open
}
