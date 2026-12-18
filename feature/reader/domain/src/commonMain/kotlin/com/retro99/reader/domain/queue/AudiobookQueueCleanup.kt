package com.retro99.reader.domain.queue

import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.map
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Servers that were in [before] and are gone from [after], or were signed in and are not any
 * more: their books can no longer play. Both map a server id to "signed in". A server only in
 * [after] is new; nothing is gone because it was never seen.
 */
internal fun serversGone(before: Map<String, Boolean>, after: Map<String, Boolean>): Set<String> =
    before.filter { (id, signedIn) -> id !in after || (signedIn && after[id] == false) }.keys

/**
 * Takes queued books off the Up next queue when their server is removed or signed out. Only a
 * change seen while running counts, and at start the books of servers missing from the first list
 * (an empty one too). A sign-in that flickers for under [SETTLE_MS] is not a sign-out.
 */
@Single(binds = [AppInitializer::class])
class AudiobookQueueCleanup(
    @Provided private val registry: ServerRegistry,
    @Provided private val queue: AudiobookQueue,
    @Provided private val users: UserRegistry,
    @Provided private val preferences: Preferences,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AppInitializer {
    @OptIn(FlowPreview::class)
    override fun initialize() {
        val states = combine(registry.observeAllServers(), registry.observeAllAuthStates()) { servers, auth ->
            servers.associate { it.id to (auth[it.id] !is ServerAuthState.NotAuthenticated) }
        }.debounce(SETTLE_MS)
        scope.launch { followServers(states, queuedServers = { queue.entries.value.map { it.serverId }.toSet() }, onGone = queue::removeServers) }
        // A deleted profile's queue key would stay in the preferences for good.
        scope.launch {
            followProfiles(users.observeAllProfiles().map { list -> list.map { it.id }.toSet() }) { gone ->
                AudiobookQueue.forgetProfiles(preferences, gone)
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 3_000L
    }
}

/** Each change of [states] hands [onGone] the servers it lost; the first list is the baseline, and only drops queued books of servers it lacks. */
internal suspend fun followServers(states: Flow<Map<String, Boolean>>, queuedServers: () -> Set<String> = { emptySet() }, onGone: (Set<String>) -> Unit) {
    var last: Map<String, Boolean>? = null
    states.collect { now ->
        // First list: tells which queued books lost their server while the app was closed. The registry
        // reads its servers when it is built and the list is debounced, so an empty one means no servers.
        val gone = last?.let { serversGone(it, now) } ?: (queuedServers() - now.keys)
        gone.takeIf { it.isNotEmpty() }?.let(onGone)
        last = now
    }
}

/** Each change of [profiles] hands [onGone] the profile ids it lost; the first list is only a baseline. */
internal suspend fun followProfiles(profiles: Flow<Set<String>>, onGone: (Set<String>) -> Unit) {
    var last: Set<String>? = null
    profiles.collect { now ->
        (last.orEmpty() - now).takeIf { it.isNotEmpty() }?.let(onGone)
        last = now
    }
}
