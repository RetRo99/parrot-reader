package com.retro99.server.parrotcloud

import com.retro99.base.book.CloudBookIdentity
import com.retro99.database.api.library.CopyFingerprintDatabase
import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxTwinCheckImplTest {
    private val registry = Registry(listOf(server("dbx", ServerType.Dropbox), server("abs", ServerType.Audiobookshelf)))
    private val prints = Prints(listOf(print("dbx", "hash-dbx"), print("abs", "hash-abs")))
    private val library = ParrotTestLibraryBooksDatabase(
        book("placeholder", CloudBookIdentity.DROPBOX_TITLE, hash = null),
        book("renamed-twin", "Emma", hash = "hash-dbx"),
        book("abs-copy", "Emma", hash = "hash-abs"),
        book("other-algorithm", "Emma", hash = "hash-dbx", algorithm = "md5"),
        book("plain", "Emma", hash = "hash-none"),
        book("unhashed", "Emma", hash = null),
    )
    private val twins = DropboxTwinCheckImpl(library, prints, registry)

    @Test
    fun `a book with the placeholder title is a twin`() = runTest {
        assertTrue(twins.isTwin("placeholder"))
    }

    @Test
    fun `a renamed book whose file matches a Dropbox copy fingerprint is a twin`() = runTest {
        assertTrue(twins.isTwin("renamed-twin"))
    }

    @Test
    fun `a book matching only a fingerprint of another kind of server is not a twin`() = runTest {
        assertFalse(twins.isTwin("abs-copy"))
    }

    @Test
    fun `a book with another hash algorithm or no match or no hash or no row is not a twin`() = runTest {
        for (id in listOf("other-algorithm", "plain", "unhashed", "gone")) assertFalse(twins.isTwin(id), id)
    }

    @Test
    fun `without a Dropbox server no fingerprint makes a twin`() = runTest {
        val none = DropboxTwinCheckImpl(library, prints, Registry(listOf(server("abs", ServerType.Audiobookshelf))))

        assertFalse(none.isTwin("renamed-twin"))
    }

    @Test
    fun `one pass loads the servers and fingerprints once for any number of rows`() = runTest {
        val pass = twins.forPass()

        repeat(4) { assertTrue(pass.isTwin("renamed-twin")) }
        assertFalse(pass.isTwin("abs-copy"))
        assertFalse(pass.isTwin("plain"))
        assertEquals(1, registry.loads)
        assertEquals(1, prints.loads)
    }

    @Test
    fun `a pass that needs no fingerprint loads none`() = runTest {
        val pass = twins.forPass()

        assertTrue(pass.isTwin("placeholder"))
        assertFalse(pass.isTwin("unhashed"))
        assertEquals(0, registry.loads)
        assertEquals(0, prints.loads)
    }

    @Test
    fun `a new pass sees a fingerprint made since the last one`() = runTest {
        val first = twins.forPass()
        assertFalse(first.isTwin("plain"))
        prints.rows += print("dbx", "hash-none")

        assertTrue(twins.forPass().isTwin("plain"))
    }

    private fun book(id: String, title: String, hash: String?, algorithm: String = "sha256") =
        LibraryBookEntity(id, title, sourceContentHash = hash, sourceContentHashAlgorithm = hash?.let { algorithm }, addedAt = "2026-01-01")

    private fun print(serverId: String, hash: String) = CopyFingerprintEntity(serverId, "copy-$serverId", "ebook", "sha256", hash, 1L, "2026-01-01")

    private fun server(id: String, type: ServerType) = ServerConfig(id = id, name = id, type = type, baseUrl = "https://$id.example", addedAt = 0L)

    private class Prints(initial: List<CopyFingerprintEntity>) : CopyFingerprintDatabase {
        val rows = initial.toMutableList()
        var loads = 0
        override suspend fun upsert(fingerprint: CopyFingerprintEntity) { rows += fingerprint }
        override suspend fun forCopy(serverId: String, copyUuid: String) = rows.filter { it.serverId == serverId && it.copyUuid == copyUuid }
        override suspend fun all(): List<CopyFingerprintEntity> { loads++; return rows.toList() }
        override suspend fun copyExists(serverId: String, copyUuid: String) = false
        override suspend fun deleteForServer(serverId: String) = Unit
    }

    private class Registry(private val servers: List<ServerConfig>) : ServerRegistry {
        var loads = 0
        override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAllServers(): List<ServerConfig> { loads++; return servers }
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = flowOf(emptyMap())
        override suspend fun getServer(serverId: String) = servers.find { it.id == serverId }
        override suspend fun updateServer(config: ServerConfig) = error("unused")
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = servers
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
        override suspend fun removeServer(serverId: String) = error("unused")
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = error("unused")
        override suspend fun isAuthenticated(serverId: String) = false
        override suspend fun saveCredentials(credentials: ServerCredentials) = error("unused")
        override suspend fun getCredentials(serverId: String): ServerCredentials? = null
        override suspend fun clearCredentials(serverId: String) = error("unused")
        override suspend fun clearAllCredentials() = error("unused")
        override suspend fun deactivateServer(serverId: String) = error("unused")
    }
}
