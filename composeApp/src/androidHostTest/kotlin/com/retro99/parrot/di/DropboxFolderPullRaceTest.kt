package com.retro99.parrot.di

import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.SourceExtras
import com.retro99.server.dropbox.DropboxConnectOutcome
import com.retro99.server.dropbox.DropboxConnection
import com.retro99.server.dropbox.DropboxLibraries
import com.retro99.server.dropbox.DropboxSourceExtras
import com.retro99.server.dropbox.DropboxStateStore
import com.retro99.server.dropbox.DropboxSyncResult
import com.retro99.server.dropbox.DropboxTokenGrant
import com.retro99.server.implementation.ServerSourceDefinitions
import com.retro99.user.api.UserRegistry
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DropboxFolderPullRaceTest {
    @Test
    fun `an in-flight pulled folder cannot replace a newer local scan`() =
        assertLocalFolderSurvives(renameRemotely = false)

    @Test
    fun `a stale folder pull cannot partially apply a server rename`() =
        assertLocalFolderSurvives(renameRemotely = true)

    private fun assertLocalFolderSurvives(renameRemotely: Boolean) {
        RealAppGraph(dropboxKey = "test-dropbox-key", respond = { request ->
            val response = when (request.url.encodedPath) {
                "/oauth2/token" -> """{"access_token":"fixture-access","token_type":"bearer","expires_in":14400}"""
                "/2/files/list_folder" -> {
                    assertTrue("/local-books" in request.body.toByteArray().decodeToString())
                    """{"entries":[],"cursor":"local-cursor","has_more":false}"""
                }
                else -> error("Unexpected fixture request " + request.url.encodedPath)
            }
            respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).use { graph ->
            runBlocking {
                withTimeout(20_000L) {
                    val koin = graph.koin
                    val users = koin.get<UserRegistry>()
                    users.createProfile("a", "A", null)
                    users.setActiveProfile("a")
                    val connection = koin.get<DropboxConnection>()
                    val serverId = assertIs<DropboxConnectOutcome.Connected>(
                        connection.connect(DropboxTokenGrant("initial-access", "fixture-refresh", 14_400, "dbid:fixture")),
                    ).serverId
                    val real = koin.get<ServerRegistry>()
                    val registry = object : ServerRegistry by real {
                        override suspend fun addressSalt() = ByteArray(16) { it.toByte() }
                    }
                    val config = assertNotNull(registry.getServer(serverId))
                    val states = koin.get<DropboxStateStore>()
                    val extras = DropboxSourceExtras(states)
                    val library = assertNotNull(koin.get<DropboxLibraries>().library(serverId))
                    states.update(serverId) {
                        it.copy(folderPath = "/original-books", cursor = "original-cursor", firstScanDone = true)
                    }
                    val (name, held) = ServerSourceDefinitions(registry, listOf(extras)).current().entries.single()
                    val pulled = assertNotNull(SourceDefinition.decode(held)).copy(
                        name = if (renameRemotely) "Remote Dropbox name" else config.name,
                        extras = JsonObject(mapOf("folderPath" to JsonPrimitive("/remote-books"))),
                    ).encode()

                    val readFolder = CompletableDeferred<Unit>()
                    val resumePull = CompletableDeferred<Unit>()
                    val gatedExtras = object : SourceExtras by extras {
                        override suspend fun read(server: ServerConfig): JsonObject? {
                            val folder = extras.read(server)
                            if (readFolder.complete(Unit)) resumePull.await()
                            return folder
                        }
                    }
                    val source = ServerSourceDefinitions(registry, listOf(gatedExtras))
                    val pull = async { source.applyIfHeld(name, pulled, held) }
                    readFolder.await()
                    val local = try {
                        assertEquals(DropboxSyncResult.Synced, library.changeFolder("/local-books"))
                        states.get(serverId).also {
                            assertEquals("/local-books", it.folderPath)
                            assertEquals("local-cursor", it.cursor)
                            assertTrue(it.firstScanDone)
                            assertFalse(it.rescan)
                        }
                    } finally {
                        resumePull.complete(Unit)
                    }

                    val applied = pull.await()
                    val after = states.get(serverId)
                    assertEquals(config, registry.getServer(serverId), "a stale mixed pull must leave the registry untouched")
                    assertEquals("/local-books", after.folderPath, "the newer local folder survives the stale pull")
                    assertEquals(local, after, "the newer local scan state survives intact")
                    assertFalse(applied)
                }
            }
        }
    }
}
