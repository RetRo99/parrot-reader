package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.parrot.lifecycle.AppVisibilityReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

/**
 * Reads the server's book-storage flag once at start and again every time Parrot comes
 * to the front; the sign-in read is done by the flag's own implementation.
 */
@Single(binds = [AppInitializer::class])
class CloudBookStorageInitializer(
    private val cloudBookStorage: CloudBookStorage,
    private val visibility: AppVisibilityReporter,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AppInitializer {
    override fun initialize() {
        scope.launch {
            cloudBookStorage.refresh()
            visibility.inFront.filter { inFront -> inFront }.collect { cloudBookStorage.refresh() }
        }
    }
}
