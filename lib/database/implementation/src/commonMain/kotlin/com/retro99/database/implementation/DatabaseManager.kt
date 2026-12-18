 package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import co.touchlab.kermit.Logger
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

internal object DatabaseManagerLogMessages {
    const val PROFILE_CHANGED = "Active profile changed; switching database"
    const val DATABASE_OPENED = "Opened database for active profile"
}

private const val NO_PROFILE = "No active user profile. Cannot access database."

/** Access to a profile's database: [DatabaseManager] in the app. */
interface DatabaseAccess {
    suspend fun <T> read(block: suspend AppDatabase.() -> T): T
    suspend fun <T> write(block: suspend AppDatabase.() -> T): T
    fun <T> observe(query: AppDatabase.() -> Flow<T>): Flow<T>
}

/** One fixed database, for DAOs that tests build without a manager: nothing waits. */
internal class FixedDatabaseAccess(private val database: () -> AppDatabase) : DatabaseAccess {
    override suspend fun <T> read(block: suspend AppDatabase.() -> T): T = withContext(Dispatchers.IO) { database().block() }
    override suspend fun <T> write(block: suspend AppDatabase.() -> T): T = read(block)
    override fun <T> observe(query: AppDatabase.() -> Flow<T>): Flow<T> = flow { emitAll(database().query()) }
}

/**
 * Manages database instances per user profile.
 * 
 * Each user has their own isolated database. When the active user changes,
 * the manager closes the old database and opens the new one.
 */
@Single
class DatabaseManager(
    @Provided private val userRegistry: UserRegistry,
    private val driverFactory: SqlDriverFactory,
) : ProfileDatabaseSession, DatabaseAccess, ProfileDatabaseDeleter {
    private val logger = Logger.withTag("čič")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    private var currentUserId: String? = null
    private var currentDriver: SqlDriver? = null
    @Volatile
    private var currentDatabase: AppDatabase? = null
    private val openDatabase = MutableStateFlow(OpenDatabase(userRegistry.getActiveProfileId()))
    // Reads and writes running on the open database; a switch closes it only once there are none.
    private val holds = MutableStateFlow(0)

    init {
        // React to user profile changes
        userRegistry.observeActiveProfile()
            .map { it?.id }
            .distinctUntilChanged()
            .onEach { userId ->
                if (userId != currentUserId) {
                    logger.d { DatabaseManagerLogMessages.PROFILE_CHANGED }
                    switchToUser(userId)
                }
            }
            .launchIn(scope)
    }

    /**
     * Deletes [profileId]'s database files; [UserRegistry.deleteProfile] calls it once the profile is removed.
     * Never an active or still registered profile's: a still-open database of a profile no longer active is closed first.
     */
    override suspend fun deleteProfileDatabase(profileId: String) {
        mutex.withLock {
            try {
                val active = userRegistry.getActiveProfileId()
                if (active == profileId || userRegistry.getProfile(profileId) != null) {
                    logger.w { "Not deleting the database of an active or still registered profile" }
                    return
                }
                // The registry moved to another profile first; its switch may not have run yet.
                if (profileId == currentUserId) switchToUserLocked(active)
                if (!driverFactory.deleteUserDatabase(profileId)) {
                    logger.w { "Could not delete a deleted profile's database" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.e(e) { "Could not delete a deleted profile's database" }
            }
        }
    }

    private suspend fun switchToUser(userId: String?) {
        mutex.withLock {
            // withProfile may have opened this profile while we waited; reopening would close it under its flows.
            if (userId != currentUserId) {
                try {
                    switchToUserLocked(userId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Reads and queries fail with it; thrown on, it would end this collector (and crash the app).
                    logger.e(e) { "Could not open the database for the active profile" }
                }
            }
        }
    }

    private suspend fun switchToUserLocked(userId: String?) {
        // Observers leave the old database before its driver closes, and reads and writes on it finish there.
        openDatabase.value = OpenDatabase(userId)
        holds.first { it == 0 }
        currentDriver?.close()
        currentDriver = null
        currentDatabase = null
        // Where renamed books went belongs to the database just closed: forget it whenever the open profile changes, none to a profile included.
        if (currentUserId != userId) LibraryBookRedirects.clear()
        currentUserId = userId

        if (userId != null) {
            val database = try {
                val driver = driverFactory.createDriver(userId)
                currentDriver = driver
                repairMissingSchemaObjects(driver)
                AppDatabase(driver).also {
                    LibraryBookRedirects.openProfile(userId, it.libraryBookQueries.getDeletedLibraryBookIds().executeAsList())
                }
            } catch (e: Throwable) {
                // Not this profile's database any more: a later switch, or withProfile, tries again.
                runCatching { currentDriver?.close() }
                currentDriver = null
                currentUserId = null
                openDatabase.value = OpenDatabase(userId, failure = e)
                throw e
            }
            // Stored before it is published: a write woken by the publish asks getDatabase() for it again.
            currentDatabase = database
            openDatabase.value = OpenDatabase(userId, database)
            logger.d { DatabaseManagerLogMessages.DATABASE_OPENED }
        } else {
            logger.d { "No active user, database closed" }
        }
    }

    /**
     * Get the current user's database.
     * @throws IllegalStateException if no user is active
     */
    fun getDatabase(): AppDatabase {
        return currentDatabase
            ?: throw IllegalStateException(NO_PROFILE)
    }

    /**
     * A query on the open database, built only once one is open: it waits while a profile's
     * database opens, and moves to the new database when the profile switches. With no
     * active profile, or a database that could not open, it fails.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun <T> observe(query: AppDatabase.() -> Flow<T>): Flow<T> =
        openDatabase.flatMapLatest { open ->
            val database = open.database
            when {
                // The registry is asked too: a profile just made active is opened a moment later.
                open.userId == null && userRegistry.getActiveProfileId() == null -> flow { getDatabase() }
                open.failure != null -> flow { throw openFailed(open.failure) }
                database == null -> emptyFlow()
                else -> database.query().catch { error ->
                    // A query that was still running when its database closed for a switch.
                    if (openDatabase.value === open) throw error
                }
            }
        }

    /**
     * A one-shot read on the IO dispatcher, on the database of the profile active when it is
     * asked: it waits while that database opens (app start, a switch), follows a newer switch,
     * and fails at once with no active profile, or when that database could not open. A switch closes the database only after [block]
     * returns, so [getDatabase] inside it is that database too.
     */
    override suspend fun <T> read(block: suspend AppDatabase.() -> T): T =
        withContext(Dispatchers.IO) { hold(follow = true, block) }

    /**
     * A write, run as [read], except that it never follows a newer switch: if another profile
     * becomes active before the asked-for profile's database opens, it fails instead of landing
     * in the other profile's database.
     */
    override suspend fun <T> write(block: suspend AppDatabase.() -> T): T =
        withContext(Dispatchers.IO) { hold(follow = false, block) }

    private suspend fun <T> hold(follow: Boolean, block: suspend AppDatabase.() -> T): T {
        // Inside another read or write: its database. Waiting for a newer one would wait on the switch it holds up.
        currentCoroutineContext()[Held]?.let { return it.database.block() }
        var wanted = userRegistry.getActiveProfileId() ?: throw IllegalStateException(NO_PROFILE)
        while (true) {
            val database = openDatabase.value.databaseOf(wanted) ?: awaitOpen(wanted)
            if (database == null) {
                check(follow) { "The active profile changed before its database opened. Cannot write." }
                wanted = userRegistry.getActiveProfileId() ?: throw IllegalStateException(NO_PROFILE)
                continue
            }
            holds.update { it + 1 }
            try {
                // A switch that began before the hold was taken closes this database: ask again.
                if (openDatabase.value.database === database) return withContext(Held(database)) { database.block() }
            } finally {
                holds.update { it - 1 }
            }
        }
    }

    /** [profileId]'s database once it is open, or null if another profile becomes active first; throws if it cannot open. */
    private suspend fun awaitOpen(profileId: String): AppDatabase? {
        val open = combine(openDatabase, userRegistry.observeActiveProfile()) { open, active -> open.takeIf { active?.id == profileId } }
            .first { open -> open == null || open.userId == profileId && (open.database != null || open.failure != null) }
        open?.failure?.let { throw openFailed(it) }
        return open?.database
    }

    private fun OpenDatabase.databaseOf(profileId: String): AppDatabase? = database.takeIf { userId == profileId }

    private fun openFailed(failure: Throwable) = IllegalStateException("The profile's database could not be opened", failure)

    /** The profile whose database is wanted (null: none), and that database once it is open or why it could not. */
    private data class OpenDatabase(val userId: String?, val database: AppDatabase? = null, val failure: Throwable? = null)

    private class Held(val database: AppDatabase) : AbstractCoroutineContextElement(Held) {
        companion object Key : CoroutineContext.Key<Held>
    }

    /**
     * Check if a database is currently available.
     */
    fun isDatabaseAvailable(): Boolean {
        return currentDatabase != null
    }

    /**
     * Get the current user ID, or null if no user is active.
     */
    fun getCurrentUserId(): String? {
        return currentUserId
    }

    override suspend fun <T> withProfile(
        localProfileId: String,
        operation: suspend () -> T,
    ): T {
        return mutex.withLock {
            check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
                "Database operation started for an inactive profile"
            }
            if (currentUserId != localProfileId || currentDatabase == null) {
                switchToUserLocked(localProfileId)
            }
            // Reads and writes inside use this profile's database: no switch can close it while the lock is held.
            val result = withContext(Held(getDatabase())) { operation() }
            check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
                "Database operation completed for an inactive profile"
            }
            result
        }
    }

    /**
     * Close the current database. Called when the app is shutting down.
     */
    suspend fun close() {
        mutex.withLock {
            openDatabase.value = OpenDatabase(null)
            currentDriver?.close()
            currentDriver = null
            currentDatabase = null
            currentUserId = null
        }
    }
}
