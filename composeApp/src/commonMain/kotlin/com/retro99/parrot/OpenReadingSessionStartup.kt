package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * When a profile is open, at app start and at each switch: saves the reading sessions a reloaded
 * or closed page, or an app killed in the background, left kept in that profile (OpenReadingSession).
 */
// shortcut: Statistics opened within the first moments of a start can load before this lands and
// show it only on its next load; make Statistics wait for saveLeft() if that is ever seen.
@Single(binds = [AppInitializer::class])
class OpenReadingSessionStartup(
    private val openReadingSession: OpenReadingSession,
    @Provided private val users: UserRegistry,
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun initialize() {
        scope.launch {
            users.observeActiveProfile().filterNotNull().map { it.id }.distinctUntilChanged().collect {
                // A session that cannot be saved must not stop the app.
                runCatching { openReadingSession.saveLeft() }
            }
        }
    }
}
