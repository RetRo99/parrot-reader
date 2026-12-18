package com.retro99.settings.ui.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.retro99.base.server.ServerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Recheck the same account at confirmation so a late queued change gets the warning too. */
@Composable
internal fun BulkSignOutPrompt(
    readCloudChanges: suspend () -> BulkCloudPending,
    syncCloudChanges: suspend (BulkCloudPending) -> BulkCloudPending,
    accounts: List<BulkSignOutAccount>,
    hasCatalogue: Boolean,
    keptIntegrations: List<String>,
    onConfirm: (BulkCloudPending) -> Unit,
    onDismiss: () -> Unit,
    checkCloudOnOpen: Boolean = accounts.any { it.type == ServerType.ParrotCloud },
) {
    var pending by remember(checkCloudOnOpen) { mutableStateOf(if (checkCloudOnOpen) null else BulkCloudPending()) }
    var progress by remember(checkCloudOnOpen) { mutableStateOf(if (checkCloudOnOpen) BulkSignOutProgress.Checking else null) }
    val scope = rememberCoroutineScope()

    suspend fun read(confirmAgainst: BulkCloudPending? = null, retried: Boolean = false) {
        progress = BulkSignOutProgress.Checking
        try {
            val latest = readCloudChanges()
            pending = latest
            progress = BulkSignOutProgress.Synced.takeIf {
                retried && latest.changes.uploadableCount == 0 && latest.changes.parkedCount == 0 && latest.changes.conflictCount == 0
            }
            if (confirmAgainst != null && confirmAgainst.covers(latest)) onConfirm(latest)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            pending = null
            progress = BulkSignOutProgress.CheckFailed
        }
    }

    LaunchedEffect(checkCloudOnOpen) { if (checkCloudOnOpen) read() }
    CatalogueSignOutEverythingDialog(
        hasCatalogue = hasCatalogue,
        accounts = accounts,
        keptIntegrations = keptIntegrations,
        pending = pending,
        progress = progress,
        onDismiss = onDismiss,
        onConfirm = {
            val acknowledged = pending
            if (acknowledged != null && progress != BulkSignOutProgress.Checking && progress != BulkSignOutProgress.Syncing) {
                progress = BulkSignOutProgress.Checking
                scope.launch { read(acknowledged) }
            }
        },
        onRetryCheck = { scope.launch { read(retried = true) } },
        onSyncFirst = {
            val acknowledged = pending
            if (acknowledged?.accountId != null && progress != BulkSignOutProgress.Checking && progress != BulkSignOutProgress.Syncing) {
                progress = BulkSignOutProgress.Syncing
                scope.launch {
                    try {
                        val remainder = syncCloudChanges(acknowledged)
                        pending = remainder
                        progress = BulkSignOutProgress.Synced.takeIf {
                            remainder.changes.uploadableCount == 0 && remainder.changes.parkedCount == 0 && remainder.changes.conflictCount == 0
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                        progress = BulkSignOutProgress.SyncFailed
                    }
                }
            }
        },
    )
}
