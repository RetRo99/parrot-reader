package com.retro99.parrot

import co.touchlab.kermit.Logger
import com.retro99.base.AppInitializer
import com.retro99.books.data.LibraryBookMergerImpl
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * When a profile is open, at app start and at each switch: finishes the settings moves of a book rename or merge whose
 * process died after the database commit (QA-BUG-0874).
 */
@Single(binds = [AppInitializer::class])
class BookSettingsMoveStartup(
    private val merger: LibraryBookMergerImpl,
    @Provided private val users: UserRegistry,
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun initialize() {
        scope.launch {
            users.observeActiveProfile().filterNotNull().map { it.id }.distinctUntilChanged().collect {
                try {
                    merger.resumePendingMoves()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // A move that cannot be finished must not stop the app; its record stays for the next start.
                    Logger.withTag("BookSettingsMoveStartup").w(error) { "Pending book settings moves not finished" }
                }
            }
        }
    }
}
