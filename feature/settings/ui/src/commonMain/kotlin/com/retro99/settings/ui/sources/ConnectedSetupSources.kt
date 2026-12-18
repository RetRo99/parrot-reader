package com.retro99.settings.ui.sources

import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.CatalogueSourceStatus
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** The setup sources (by `SetupSource` id) connected now, in the order setup lists them. */
internal fun setupSourceIds(
    servers: List<ServerConfig>,
    auth: Map<String, ServerAuthState>,
    catalogues: List<CatalogueSourceStatus>,
): List<String> {
    // Connected means usable: a signed in account or server, a catalogue that is on and open or signed in.
    val types = servers.filter { auth[it.id] is ServerAuthState.Authenticated }.map { it.type }.toSet()
    val catalogueWorks = catalogues.any { it.config.enabled && it.status.access.let { a -> a is ServerAccessState.Public || a is ServerAccessState.SignedIn } }
    return listOf(
        "storyteller" to (ServerType.Storyteller in types),
        "audiobookshelf" to (ServerType.Audiobookshelf in types),
        "opds" to catalogueWorks,
        "dropbox" to (ServerType.Dropbox in types),
    ).filter { it.second }.map { it.first }
}

/**
 * Setup step 2 reads which sources are connected from here: only the server registry and the catalogue list,
 * so reading it sends no analytics and checks no server's address.
 */
@Factory
class ConnectedSetupSources(
    @Provided private val registry: ServerRegistry,
    @Provided private val catalogues: CatalogueAccessProvider,
) {
    /** Emits only real lists: nothing until the registry and the catalogues have both answered once. */
    fun observe(): Flow<List<String>> =
        combine(registry.observeAllServers(), registry.observeAllAuthStates(), catalogues.observeSources(), ::setupSourceIds)
}
