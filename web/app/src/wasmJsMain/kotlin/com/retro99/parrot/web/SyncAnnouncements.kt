package com.retro99.parrot.web

import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.ui.syncErrorMessage
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncStatus
import com.retro99.translations.StringRes
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import resources.translations.parrot_cloud_all_synced
import resources.translations.parrot_cloud_offline_sync_web

/**
 * Starts the screen-reader announcements: the reader's events (screen-reader.mjs) and sync's end,
 * in the words the account screen shows (CloudAccountScreen.kt). A "complete" that moved nothing is not spoken:
 * sync runs by itself at start and whenever the tab comes to the front.
 */
fun startScreenReaderAnnouncements(sync: SyncRepository, bookStorage: CloudBookStorage) {
    installParrotScreenReader()
    MainScope().launch {
        sync.observeStatus()
            .map<SyncStatus, Pair<StringResource, Boolean>?> { status ->
                when (status) {
                    is SyncStatus.Completed -> if (status.pushedCount + status.pulledCount == 0) null else StringRes.parrot_cloud_all_synced to false
                    is SyncStatus.Failed -> syncErrorMessage(status.error, bookStorageEnabled = bookStorage.enabled.value) to true
                    is SyncStatus.Offline -> StringRes.parrot_cloud_offline_sync_web to false
                    else -> null
                }
            }
            .distinctUntilChanged() // after a run (null) the same text is spoken again
            .filterNotNull()
            .collect { (res, urgent) -> announce(getString(res).removePrefix("✓ "), urgent) }
    }
}
