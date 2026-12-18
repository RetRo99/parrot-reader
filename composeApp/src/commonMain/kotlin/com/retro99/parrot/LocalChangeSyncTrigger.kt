package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.base.nowMillis
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.saved.SavedItemsDatabase
import com.retro99.database.api.shelves.SavedItemTagsDatabase
import com.retro99.database.api.shelves.SmartShelvesDatabase
import com.retro99.database.api.shelves.UserShelvesDatabase
import com.retro99.server.api.ParrotCloudLibraryState
import com.retro99.sync.domain.RoutineSyncSchedule
import com.retro99.sync.domain.RoutineSyncScheduler
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Local edits Parrot Cloud has to hear about start a sync on their own, through
 * [RoutineSyncScheduler]: 3 s after the last edit, at most one sync per 15 s, and never later than
 * 30 s after the first edit. Before this only Sync now, startup, resume, leaving the app and a
 * returning network pushed them. Rows a sync writes itself (pulled changes, accepted revisions)
 * do not count: changes seen while a sync runs, or within [ECHO_MS] after it, are kept in one flag
 * and requested when that window ends. A sync that writes nothing ends the chain; one that pulls
 * rows costs one more pass, which pulls nothing. Nothing is requested unless [active] says
 * Parrot Cloud is signed in (null while restoring counts as not yet).
 */
internal fun CoroutineScope.syncOnLocalChanges(
    changes: Flow<Any?>,
    status: Flow<SyncStatus>,
    active: Flow<Boolean?>,
    nowMillis: () -> Long,
    requestSync: suspend (RoutineSyncSchedule) -> Unit,
) {
    val scheduler = RoutineSyncScheduler(this, nowMillis, requestSync)
    val windowEnds = Channel<Unit>(Channel.CONFLATED)
    var quietUntil = 0L
    var pending = false
    var signedIn = false
    launch {
        // One collector, so the quiet window and the edits are read in order.
        merge(status.map { it }, changes.map { LocalChange }, active.map { it }, windowEnds.receiveAsFlow().map { WindowEnd })
            .collect { event ->
                when (event) {
                    LocalChange -> if (!signedIn) Unit else if (nowMillis() >= quietUntil) scheduler.markDirty() else pending = true
                    WindowEnd -> if (pending && nowMillis() >= quietUntil) {
                        pending = false
                        // Signed out during the window: the edit stays local, as every edit made signed out.
                        if (signedIn) scheduler.markDirty()
                    }
                    is Boolean -> signedIn = event
                    null -> signedIn = false
                    is SyncStatus.Running -> quietUntil = Long.MAX_VALUE
                    else -> if (quietUntil == Long.MAX_VALUE) {
                        quietUntil = nowMillis() + ECHO_MS
                        launch {
                            delay(ECHO_MS)
                            windowEnds.send(Unit)
                        }
                    }
                }
            }
    }
}

private object WindowEnd

private object LocalChange

internal const val ECHO_MS = 2_000L

/** Each table's changes after the value it starts with (and after a profile switch, its new value). */
private fun Flow<Any?>.edits(): Flow<Any?> = distinctUntilChanged().drop(1)

@Single(binds = [AppInitializer::class])
class LocalChangeSyncInitializer(
    @Provided private val syncRepository: SyncRepository,
    @Provided private val shelves: UserShelvesDatabase,
    @Provided private val smartShelves: SmartShelvesDatabase,
    @Provided private val savedItemTags: SavedItemTagsDatabase,
    @Provided private val savedItems: SavedItemsDatabase,
    @Provided private val overrides: BookOverridesDatabase,
    @Provided private val readerSettings: ReaderSettingsDatabase,
    @Provided private val parrotCloud: ParrotCloudLibraryState,
) : AppInitializer {
    override fun initialize() {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).syncOnLocalChanges(
            changes = merge(
                shelves.observeShelves().edits(),
                shelves.observeShelfBooks().edits(),
                shelves.observeTags().edits(),
                smartShelves.observeSmartShelves().edits(),
                savedItemTags.observeSavedItemTags().edits(),
                savedItems.observeAll().edits(),
                overrides.observeOverrides().edits(),
                // Reader settings, reading goals and hand finish marks.
                readerSettings.observeAll().edits(),
            ),
            status = syncRepository.observeStatus(),
            active = parrotCloud.observeIsActive(),
            nowMillis = ::nowMillis,
            requestSync = { schedule ->
                syncRepository.requestSync(SyncRequest(reason = SyncTriggerReason.LOCAL_CHANGE, routineSchedule = schedule))
            },
        )
    }
}
