package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.usecase.ObserveSyncStatusUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

/**
 * Queues the backup of a book that was imported before its metadata had reached
 * Parrot Cloud. A book is remembered at import time, and this is what tries it
 * again: once at startup, and after every completed sync, which is when a book
 * pushed by that sync has the cloud identity its file needs.
 */
@Single(binds = [AppInitializer::class])
class AutoBackupPromotionInitializer(
    private val autoBackupCoordinator: AutoBackupCoordinator,
    private val observeSyncStatusUseCase: ObserveSyncStatusUseCase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AppInitializer {

    override fun initialize() {
        scope.launch {
            runCatching { autoBackupCoordinator.promoteWaiting() }
            observeSyncStatusUseCase()
                .filterIsInstance<SyncStatus.Completed>()
                .collect { runCatching { autoBackupCoordinator.promoteWaiting() } }
        }
    }
}
