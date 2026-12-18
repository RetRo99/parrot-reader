package com.retro99.parrot.di

import com.retro99.server.api.ServerRegistry
import com.retro99.server.dropbox.DropboxConnectOutcome
import com.retro99.server.dropbox.DropboxConnection
import com.retro99.server.dropbox.DropboxLibraries
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStateStore
import com.retro99.server.dropbox.DropboxSync
import com.retro99.server.dropbox.DropboxTokenGrant
import com.retro99.server.dropbox.DropboxTokenStorage
import com.retro99.user.api.UserRegistry
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The web keeps the refresh token sealed; every platform revokes it on Disconnect (docs/web-dropbox-signin-plan.md). */
class DropboxTokenStorageTest {
    /** Stands in for the web's WebCrypto seal: what is stored is never the token itself. */
    private class Sealing : DropboxTokenStorage {
        override suspend fun seal(token: String) = "sealed:" + token.reversed()
        override suspend fun open(stored: String) = stored.removePrefix("sealed:").takeIf { it != stored }?.reversed()
    }

    private class Call(val route: String, val authorization: String?, val body: String)

    private fun inGraph(
        storage: DropboxTokenStorage,
        revokeFails: Boolean = false,
        onRevoke: suspend (org.koin.core.Koin) -> Unit = {},
        test: suspend (org.koin.core.Koin, DropboxConnection, List<Call>) -> Unit,
    ) {
        val calls = mutableListOf<Call>()
        lateinit var koin: org.koin.core.Koin
        RealAppGraph(dropboxKey = "test-app-key", dropboxTokens = storage, respond = { request ->
            val route = request.url.encodedPath
            calls += Call(route, request.headers[HttpHeaders.Authorization], request.body.toByteArray().decodeToString())
            when {
                route == "/2/auth/token/revoke" && revokeFails -> onRevoke(koin).let { error("offline") }
                route == "/2/auth/token/revoke" -> onRevoke(koin).let { respond("null", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
                route == "/oauth2/token" -> respond(
                    """{"access_token":"AT-fresh","token_type":"bearer","expires_in":14400}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> error("unexpected $route")
            }
        }).use { graph ->
            koin = graph.koin
            runBlocking {
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                test(graph.koin, graph.koin.get(), calls)
            }
        }
    }

    private suspend fun DropboxConnection.connected() =
        assertIs<DropboxConnectOutcome.Connected>(connect(DropboxTokenGrant("AT", "RT-secret", 14_400, "dbid:one"))).serverId

    @Test
    fun `the stored refresh token is the sealed one and the library opens it`() = inGraph(Sealing()) { koin, connection, calls ->
        val server = connection.connected()
        val stored = koin.get<ServerRegistry>().getCredentials(server)!!.refreshToken!!
        assertEquals("sealed:terces-TR", stored)
        assertTrue("RT-secret" !in stored)

        assertEquals("AT-fresh", koin.get<DropboxLibraries>().accessToken(server))
        assertTrue("refresh_token=RT-secret" in calls.single { it.route == "/oauth2/token" }.body)
    }

    @Test
    fun `a sealed token this browser cannot open is no sign-in and nothing is sent`() = inGraph(Sealing()) { koin, connection, calls ->
        val server = connection.connected()
        val registry = koin.get<ServerRegistry>()
        registry.saveCredentials(registry.getCredentials(server)!!.copy(refreshToken = "wc1:from-another-browser"))
        assertNull(koin.get<DropboxLibraries>().library(server))
        assertNull(koin.get<DropboxLibraries>().accessToken(server))
        assertEquals(emptyList(), calls.map { it.route })
    }

    @Test
    fun `a sealed token this browser cannot open shows Reconnect until the owner reconnects`() = inGraph(Sealing()) { koin, connection, calls ->
        val server = connection.connected()
        val registry = koin.get<ServerRegistry>()
        registry.saveCredentials(registry.getCredentials(server)!!.copy(refreshToken = "wc1:from-another-browser"))
        val sync = koin.get<DropboxSync>()
        assertEquals(DropboxPhase.Reconnect, sync.status(server).phase)

        assertIs<DropboxConnectOutcome.Reconnected>(connection.connect(DropboxTokenGrant("AT", "RT-new", 14_400, "dbid:one"), server))
        assertEquals(DropboxPhase.Idle, sync.status(server).phase)
        assertEquals(emptyList(), calls.map { it.route })
    }

    @Test
    fun `disconnect stops the scan before it revokes the token`() {
        var folderAtRevoke: String? = "not revoked"
        inGraph(Sealing(), onRevoke = { koin -> folderAtRevoke = koin.get<DropboxStateStore>().get(koin.get<ServerRegistry>().getAllServers().single().id).folderPath }) { koin, connection, calls ->
            val server = connection.connected()
            koin.get<DropboxStateStore>().update(server) { it.copy(folderPath = "/folder") }
            connection.disconnect(server)
            assertEquals(1, calls.count { it.route == "/2/auth/token/revoke" })
            assertNull(folderAtRevoke, "the scan's folder was still set when the token was revoked")
            assertNull(koin.get<ServerRegistry>().getServer(server))
        }
    }

    @Test
    fun `disconnect revokes the token at Dropbox then deletes it`() = inGraph(Sealing()) { koin, connection, calls ->
        val server = connection.connected()
        connection.disconnect(server)
        val revoke = calls.single { it.route == "/2/auth/token/revoke" }
        assertEquals("Bearer AT-fresh", revoke.authorization)
        assertNull(koin.get<ServerRegistry>().getCredentials(server))
        assertNull(koin.get<ServerRegistry>().getServer(server))
    }

    @Test
    fun `disconnect while Dropbox cannot be reached still deletes the token`() = inGraph(Sealing(), revokeFails = true) { koin, connection, calls ->
        val server = connection.connected()
        connection.disconnect(server)
        assertTrue(calls.any { it.route == "/2/auth/token/revoke" })
        assertNull(koin.get<ServerRegistry>().getCredentials(server))
        assertNull(koin.get<ServerRegistry>().getServer(server))
    }

    @Test
    fun `the phones store the token as given and revoke it on disconnect`() = inGraph(DropboxTokenStorage.Plain) { koin, connection, calls ->
        val server = connection.connected()
        assertEquals("RT-secret", koin.get<ServerRegistry>().getCredentials(server)!!.refreshToken)
        connection.disconnect(server)
        assertEquals(listOf("/oauth2/token", "/2/auth/token/revoke"), calls.map { it.route })
        assertNull(koin.get<ServerRegistry>().getCredentials(server))
    }
}
