package com.retro99.settings.ui.servers

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.CloudPendingChangesRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.accountForSignOut
import com.retro99.auth.domain.usecase.BulkCloudLogout
import com.retro99.auth.domain.usecase.BulkLogoutTarget
import com.retro99.base.server.ServerType
import com.retro99.cloudaccount.domain.usecase.EnableCloudSyncUseCase
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.usecase.SyncNowUseCase
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

data class BulkCloudPending(
    val accountId: String? = null,
    val changes: CloudPendingChanges = CloudPendingChanges(),
    val target: BulkLogoutTarget? = null,
) {
    internal fun covers(latest: BulkCloudPending): Boolean =
        accountId == latest.accountId && (target == null || target == latest.target) && (
            latest.changes == changes || (latest.changes.signOutLossCount == 0 && latest.changes.conflictCount == 0)
        )
}

/** The same account and sync operations used by Parrot Cloud’s single-account sign-out. */
@Factory
class CloudBulkSignOut(
    @Provided private val accounts: CloudAccountRepository,
    @Provided private val pendingChanges: CloudPendingChangesRepository,
    @Provided private val bulkCloudLogout: BulkCloudLogout,
    @Provided private val enableSync: EnableCloudSyncUseCase,
    @Provided private val syncNow: SyncNowUseCase,
) {
    fun observeAuthState() = accounts.observeAuthState()

    suspend fun authState() = accounts.currentAuthState()

    suspend fun read(): BulkCloudPending {
        val target = bulkCloudLogout.target()
        val changes = target.cloudAccountId?.let { pendingChanges.get(it) } ?: CloudPendingChanges()
        check(bulkCloudLogout.target() == target) { "Cloud account changed while checking pending changes" }
        return BulkCloudPending(target.cloudAccountId, changes, target)
    }

    suspend fun sync(expected: BulkCloudPending): BulkCloudPending {
        val accountId = checkNotNull(expected.accountId)
        check((accounts.currentAuthState() as? CloudAuthState.SignedIn)?.account?.id == accountId)
        check(bulkCloudLogout.target() == expected.target)
        enableSync()
        check(syncNow() is SyncResult.Completed)
        return read().also { check(it.target == expected.target) }
    }
}

internal fun authoritativeSignOutAccounts(
    auth: CloudAuthState,
    cloudName: String,
    accounts: List<BulkSignOutAccount>,
): List<BulkSignOutAccount> = listOfNotNull(
    auth.accountForSignOut?.let { account ->
        BulkSignOutAccount(cloudName, ServerType.ParrotCloud, account.email?.trim()?.takeIf(String::isNotEmpty))
    },
) + accounts.filter { it.type != ServerType.ParrotCloud }
