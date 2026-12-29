package com.retro99.server.parrotcloud.prefs

import co.touchlab.kermit.Logger
import com.retro99.base.AppInitializer
import com.retro99.database.api.favorites.FavoritesDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.preferences.api.Preferences
import com.retro99.server.parrotcloud.ParrotCloudAddressSalt
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Duration.Companion.seconds

/**
 * Turns a change to a synced preference into a row, half a second later, so the local-change sync sees it, but only
 * for the profile linked to Parrot Cloud and only once its first pull finished (nothing is backfilled before it).
 * Whose edit it was is not decided here (reading the active profile after the change would race a switch):
 * [AppPreferenceSync] settles that from its own record, at start and at every switch of profile.
 *
 * The same call gives the definition rows a sync pass pulled (a server, a favorite, the Ask service) to their owners: a pass
 * only notes them and asks for this ([AppPreferenceSync.owed]), because the owners must be called outside the pass.
 */
@Single(binds = [AppInitializer::class])
class AppPreferenceSyncInitializer(
    @Provided private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val sync: AppPreferenceSync,
    @Provided private val favorites: FavoritesDatabase,
    @Provided private val library: LibraryBooksDatabase,
    @Provided private val addressSalt: ParrotCloudAddressSalt,
) : AppInitializer {
    @OptIn(FlowPreview::class)
    override fun initialize() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val log = Logger.withTag("AppPreferenceSync")
        scope.launch {
            var failed = 0
            merge(
                preferences.changes.filter(AppPreferenceSyncPolicy::isCandidate).map { },
                favorites.observeAllFavorites().map { },
                // A book arriving (a pull, an import) may be one a pulled favorite waits for.
                library.observeLibraryBooks().map { },
                sync.owed,
            )
                .onStart { emit(Unit) }
                .debounce(500)
                .collect {
                    // The account's salt names every definition row: fetched here, before the pass that needs it (a failure leaves it for the retry).
                    runCatching { addressSalt.ensure() }.onFailure { log.w(it) { "address salt not fetched" } }
                    val done = runCatching { sync.reconcileAfterChange() }.onFailure { log.w(it) { "reconcile failed" } }.getOrDefault(false)
                    // A row its owner could not take is tried again a little later, three times; after that at the next pass, change or start.
                    if (done) failed = 0 else RETRY_AFTER.getOrNull(failed++)?.let { wait -> scope.launch { delay(wait); sync.owe() } }
                }
        }
        scope.launch {
            // The first value too: the record then knows the active profile before the first edit.
            userRegistry.observeActiveProfile().map { it?.id }.distinctUntilChanged()
                .collect { runCatching { sync.restoreProfile() }.onFailure { log.w(it) { "restore failed" } } }
        }
    }

    private companion object {
        val RETRY_AFTER = listOf(2.seconds, 10.seconds, 60.seconds)
    }
}
