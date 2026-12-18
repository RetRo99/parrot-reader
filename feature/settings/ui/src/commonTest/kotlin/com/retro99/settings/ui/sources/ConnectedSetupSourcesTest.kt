package com.retro99.settings.ui.sources

import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.CatalogueAccessStatus
import com.retro99.server.api.CatalogueSourceStatus
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Setup step 2 reads the connected sources from the registry alone (QA-BUG-2896 to 2899). */
class ConnectedSetupSourcesTest {
    private fun config(id: String, type: ServerType, enabled: Boolean = true) = ServerConfig(id, "Name $id", type, "http://x", 0, enabled = enabled)
    private fun signedIn(id: String) = ServerAuthState.Authenticated(id, "rok", 0L)
    private fun catalogue(id: String, access: ServerAccessState, enabled: Boolean = true) =
        CatalogueSourceStatus(config(id, ServerType.Opds, enabled), CatalogueAccessStatus(access = access))

    private class Registry(servers: List<ServerConfig>, auth: Map<String, ServerAuthState>) : ServerRegistry {
        val serverFlow = MutableStateFlow(servers)
        val authFlow = MutableStateFlow(auth)
        override fun observeAllServers(): Flow<List<ServerConfig>> = serverFlow
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = authFlow
        override suspend fun getAllServers(): List<ServerConfig> = error("unused")
        override suspend fun getServer(serverId: String) = error("unused")
        override suspend fun updateServer(config: ServerConfig) = error("unused")
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = error("unused")
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = error("unused")
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
        override suspend fun removeServer(serverId: String) = error("unused")
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = error("unused")
        override suspend fun isAuthenticated(serverId: String) = error("unused")
        override suspend fun saveCredentials(credentials: ServerCredentials) = error("unused")
        override suspend fun getCredentials(serverId: String): ServerCredentials? = error("unused")
        override suspend fun clearCredentials(serverId: String) = error("unused")
        override suspend fun clearAllCredentials() = error("unused")
        override suspend fun deactivateServer(serverId: String) = error("unused")
    }

    private fun sources(registry: Registry, catalogues: Flow<List<CatalogueSourceStatus>> = MutableStateFlow(emptyList())) =
        ConnectedSetupSources(registry, object : CatalogueAccessProvider { override fun observeSources() = catalogues })

    // Y1: the class holds the registry and the catalogue list only: no analytics, no address check can be reached from it.
    // Every other registry call throws, so a read that strayed into one fails here.
    @Test
    fun `reading the connected sources uses only the lists and calls nothing else`() = runTest {
        val registry = Registry(listOf(config("a", ServerType.Audiobookshelf)), mapOf("a" to signedIn("a")))
        assertEquals(listOf("audiobookshelf"), sources(registry).observe().first())
    }

    // Y2: a saved row is not a connection.
    @Test
    fun `a signed out or failed server is not connected`() = runTest {
        val registry = Registry(
            listOf(config("a", ServerType.Audiobookshelf), config("s", ServerType.Storyteller), config("d", ServerType.Dropbox)),
            mapOf("a" to ServerAuthState.NotAuthenticated("a"), "s" to ServerAuthState.AuthenticationFailed("s", com.retro99.server.api.AuthError.InvalidCredentials, 0L), "d" to signedIn("d")),
        )
        assertEquals(listOf("dropbox"), sources(registry).observe().first())
    }

    @Test
    fun `a catalogue that needs sign in or is turned off is not connected but a working one is`() = runTest {
        val registry = Registry(emptyList(), emptyMap())
        assertEquals(emptyList(), sources(registry, MutableStateFlow(listOf(catalogue("o", ServerAccessState.SignInNeeded), catalogue("t", ServerAccessState.Public, enabled = false)))).observe().first())
        assertEquals(listOf("opds"), sources(registry, MutableStateFlow(listOf(catalogue("o", ServerAccessState.SignInNeeded), catalogue("w", ServerAccessState.SignedIn("rok"))))).observe().first())
    }

    // Y3: nothing is drawn until the first real list is known.
    @Test
    fun `nothing is emitted before the first real list so no row pops in`() = runTest {
        val registry = Registry(emptyList(), emptyMap())
        val working = listOf(catalogue("w", ServerAccessState.Public))
        val out = sources(registry, kotlinx.coroutines.flow.flow { emit(working) }).observe().take(1).toList()
        assertEquals(listOf(listOf("opds")), out)
    }

    // QA-BUG-2889, decided from these two tests: both cases already behave as the step needs, so the code stays and the tests pin it.
    @Test
    fun `a server that signs in after the first list gets its row in the next list`() = runTest {
        val registry = Registry(listOf(config("a", ServerType.Audiobookshelf)), emptyMap())
        val seen = mutableListOf<List<String>>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { sources(registry).observe().toList(seen) }
        assertEquals(listOf(emptyList()), seen)
        registry.authFlow.value = mapOf("a" to signedIn("a"))
        assertEquals(listOf(emptyList(), listOf("audiobookshelf")), seen)
        registry.authFlow.value = mapOf("a" to ServerAuthState.NotAuthenticated("a"))
        assertEquals(listOf("audiobookshelf"), seen[1])
        assertEquals(emptyList(), seen.last())
        job.cancel()
    }

    @Test
    fun `a catalogue the person added that was never access checked counts as connected until a check says otherwise`() = runTest {
        val registry = Registry(emptyList(), emptyMap())
        val unchecked = CatalogueSourceStatus(config("o", ServerType.Opds), CatalogueAccessStatus())
        val catalogues = MutableStateFlow(listOf(unchecked))
        val seen = mutableListOf<List<String>>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { sources(registry, catalogues).observe().toList(seen) }
        assertEquals(listOf(listOf("opds")), seen)
        catalogues.value = listOf(CatalogueSourceStatus(config("o", ServerType.Opds), CatalogueAccessStatus(access = ServerAccessState.SignInNeeded)))
        assertEquals(emptyList(), seen.last())
        job.cancel()
    }

    @Test
    fun `the list holds every kind once and in the order setup lists them`() = runTest {
        val registry = Registry(
            listOf(config("d", ServerType.Dropbox), config("s", ServerType.Storyteller), config("a1", ServerType.Audiobookshelf), config("a2", ServerType.Audiobookshelf)),
            mapOf("d" to signedIn("d"), "s" to signedIn("s"), "a1" to signedIn("a1"), "a2" to signedIn("a2")),
        )
        val both = MutableStateFlow(listOf(catalogue("o1", ServerAccessState.Public), catalogue("o2", ServerAccessState.SignedIn("rok"))))
        assertEquals(listOf("storyteller", "audiobookshelf", "opds", "dropbox"), sources(registry, both).observe().first())
    }
}
