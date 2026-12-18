package com.retro99.parrot.di

import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.dropbox.DropboxConnectOutcome
import com.retro99.server.dropbox.DropboxConnection
import com.retro99.server.dropbox.DropboxStateStore
import com.retro99.server.dropbox.DropboxTokenGrant
import com.retro99.server.dropbox.DropboxTokenStorage
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

/** Connecting and disconnecting a Dropbox account, in the app's own graph. */
class DropboxConnectionTest {
    private fun grant(account: String?, refresh: String) = DropboxTokenGrant("AT", refresh, 14_400, account)

    private fun inGraph(test: suspend (org.koin.core.Koin, DropboxConnection) -> Unit) = RealAppGraph().use { graph ->
        runBlocking {
            val users = graph.koin.get<UserRegistry>()
            users.createProfile("a", "A", null)
            users.setActiveProfile("a")
            test(graph.koin, graph.koin.get())
        }
    }

    private fun row(server: String, uuid: String) =
        DropboxFileEntity(uuid, server, "id:$uuid", "r", "h", "/b/$uuid.epub", 1, "$uuid.epub", DropboxFileState.Present, false)

    @Test
    fun `a new account becomes a server holding only its refresh token`() = inGraph { koin, connection ->
        val outcome = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:one", "RT1")))
        val registry = koin.get<ServerRegistry>()
        val server = registry.getServer(outcome.serverId)!!
        assertEquals(ServerType.Dropbox, server.type)
        assertEquals(listOf("dbid:one"), server.instanceIds)
        val credentials = registry.getCredentials(server.id)!!
        assertEquals("RT1", credentials.refreshToken)
        assertEquals("", credentials.accessToken)
        assertNull(credentials.expiresAt)
        assertEquals(listOf(server.id), registry.getAuthenticatedServers().map { it.id })
    }

    @Test
    fun `the same account again is a reconnect that stores the new token and clears the flag`() = inGraph { koin, connection ->
        val first = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:one", "RT1")))
        koin.get<DropboxStateStore>().update(first.serverId) { it.copy(needsReconnect = true) }
        val again = assertIs<DropboxConnectOutcome.Reconnected>(connection.connect(grant("dbid:one", "RT2"), reconnectServerId = first.serverId))
        assertEquals(first.serverId, again.serverId)
        val registry = koin.get<ServerRegistry>()
        assertEquals(1, registry.getAllServers().count { it.type == ServerType.Dropbox })
        assertEquals("RT2", registry.getCredentials(first.serverId)?.refreshToken)
        assertFalse(koin.get<DropboxStateStore>().get(first.serverId).needsReconnect)
        // signing in again without naming the server finds it by account
        assertIs<DropboxConnectOutcome.Reconnected>(connection.connect(grant("dbid:one", "RT3")))
        assertEquals(1, registry.getAllServers().count { it.type == ServerType.Dropbox })
    }

    @Test
    fun `another account for a reconnect changes nothing`() = inGraph { koin, connection ->
        val first = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:one", "RT1")))
        koin.get<DropboxStateStore>().update(first.serverId) { it.copy(needsReconnect = true) }
        assertIs<DropboxConnectOutcome.OtherAccount>(connection.connect(grant("dbid:two", "RT9"), reconnectServerId = first.serverId))
        val registry = koin.get<ServerRegistry>()
        assertEquals(1, registry.getAllServers().count { it.type == ServerType.Dropbox })
        assertEquals("RT1", registry.getCredentials(first.serverId)?.refreshToken)
        assertEquals(true, koin.get<DropboxStateStore>().get(first.serverId).needsReconnect)
    }

    @Test
    fun `a seal that throws leaves no server row`() = inGraph { koin, _ ->
        val failing = object : DropboxTokenStorage {
            override suspend fun seal(token: String): String = error("Could not seal the token")
            override suspend fun open(stored: String): String? = null
        }
        val connection = DropboxConnection(koin.get(), koin.get(), koin.get(), koin.get(), failing)
        assertFailsWith<IllegalStateException> { connection.connect(grant("dbid:one", "RT1")) }
        assertEquals(0, koin.get<ServerRegistry>().getAllServers().count { it.type == ServerType.Dropbox })
    }

    @Test
    fun `a second account is a second server`() = inGraph { koin, connection ->
        val one = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:one", "RT1")))
        val two = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:two", "RT2")))
        assertEquals(2, koin.get<ServerRegistry>().getAllServers().count { it.type == ServerType.Dropbox })
        assertFalse(one.serverId == two.serverId)
    }

    @Test
    fun `a grant without an account adds nothing`() = inGraph { koin, connection ->
        assertIs<DropboxConnectOutcome.NoAccount>(connection.connect(grant(null, "RT1")))
        assertEquals(0, koin.get<ServerRegistry>().getAllServers().count { it.type == ServerType.Dropbox })
    }

    @Test
    fun `disconnect removes that server with its token, rows and scan state and no other`() = inGraph { koin, connection ->
        val one = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:one", "RT1")))
        val two = assertIs<DropboxConnectOutcome.Connected>(connection.connect(grant("dbid:two", "RT2")))
        val states = koin.get<DropboxStateStore>()
        listOf(one, two).forEach { s -> states.update(s.serverId) { it.copy(folderPath = "/b", cursor = "c") } }
        koin.get<ProfileDatabaseSession>().withProfile("a") {
            val files = koin.get<DropboxFilesDatabase>()
            files.apply(one.serverId, listOf(row(one.serverId, "u1")), emptyList())
            files.apply(two.serverId, listOf(row(two.serverId, "u2")), emptyList())
        }

        connection.disconnect(one.serverId)

        val registry = koin.get<ServerRegistry>()
        assertNull(registry.getServer(one.serverId))
        assertNull(registry.getCredentials(one.serverId))
        assertNull(states.get(one.serverId).folderPath)
        assertEquals("RT2", registry.getCredentials(two.serverId)?.refreshToken)
        assertEquals("/b", states.get(two.serverId).folderPath)
        koin.get<ProfileDatabaseSession>().withProfile("a") {
            val files = koin.get<DropboxFilesDatabase>()
            assertEquals(emptyList(), files.getAll(one.serverId))
            assertEquals(listOf("u2"), files.getAll(two.serverId).map { it.bookUuid })
        }
    }
}
