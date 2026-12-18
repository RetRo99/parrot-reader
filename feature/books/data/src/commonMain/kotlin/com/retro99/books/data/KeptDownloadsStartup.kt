package com.retro99.books.data

import com.retro99.base.AppInitializer
import com.retro99.server.api.KeepServerDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** App start: a removal killed between its rows and its file moves gets its files moved (QA-BUG-0187). */
@Single(binds = [AppInitializer::class])
internal class KeptDownloadsStartup(
    @Provided private val keeper: KeepServerDownloads,
    @Provided private val fileStore: com.retro99.books.data.transfer.BookFileTransferFileStore,
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun initialize() {
        // No profile open yet, or no database: the next removal finishes them instead.
        scope.launch {
            // First the dead copies, so a pending move starts clean.
            runCatching { fileStore.deleteStaleParts() }
            runCatching { keeper.finishPendingMoves() }
        }
    }
}
