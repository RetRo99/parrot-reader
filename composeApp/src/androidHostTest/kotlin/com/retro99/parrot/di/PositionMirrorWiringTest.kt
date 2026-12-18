package com.retro99.parrot.di

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.reader.domain.usecase.ResolvePositionConflictUseCase
import com.retro99.server.api.PositionOutboxMirror
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.kosync.KosyncPositionOutboxMirror
import com.retro99.server.parrotcloud.ParrotCloudReaderRepositoryFactory
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.Koin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Koin compiler leaves out a collection constructor parameter that has a default instead of injecting `getAll()`, so a class
 * that asked for `List<PositionOutboxMirror> = emptyList()` was built with no mirror in the app while every hand-built host test
 * passed (QA-BUG-NEW-kosync-r5-7). These tests ask the app's own graph.
 */
class PositionMirrorWiringTest {

    @Test
    fun `every class that tells the destinations of a saved place holds the KOReader sync mirror in the app graph`() = inGraph { koin ->
        val parrotCloud = koin.get<ParrotCloudReaderRepositoryFactory>()

        for ((name, holder) in listOf(
            "ServerPositionLocalDataSource" to koin.get<ServerPositionLocalSource>(),
            "ResolvePositionConflictUseCase" to koin.get<ResolvePositionConflictUseCase>(),
            "ParrotCloudReaderRepositoryFactory" to parrotCloud,
        )) {
            val mirrors = holder.privateField("positionMirrors") as List<*>
            assertTrue(mirrors.any { it is KosyncPositionOutboxMirror }, "$name holds $mirrors")
            assertTrue(mirrors.all { it is PositionOutboxMirror })
        }
    }

    @Test
    fun `saving a place of a local book queues it for a signed in KOReader sync account`() = inGraph { koin ->
        val account = signedIn(koin)

        koin.get<ServerPositionLocalSource>().savePosition(place("local-book", LOCAL_SERVER_ID))

        assertEquals(listOf("local-book"), koin.get<SyncOutboxDatabase>().getPending(account.id).map { it.entityId })
    }

    @Test
    fun `saving a place through the Parrot Cloud reader queues it for the KOReader sync account too`() = inGraph { koin ->
        val account = signedIn(koin)
        val cloud = ServerConfig(id = "cloud", name = "Parrot Cloud", type = ServerType.ParrotCloud, baseUrl = "https://cloud.example", addedAt = 0L)
        val reader = koin.get<ParrotCloudReaderRepositoryFactory>().create(cloud)

        reader.saveLocalPositionWithSync("cloud-book", place("cloud-book", "cloud"))

        assertEquals(listOf("cloud-book"), koin.get<SyncOutboxDatabase>().getPending(account.id).map { it.entityId })
    }

    private suspend fun signedIn(koin: Koin): ServerConfig {
        val registry = koin.get<ServerRegistry>()
        val server = registry.addServer("KOReader sync", ServerType.Kosync, "http://nas.home:17200")
        registry.saveCredentials(ServerCredentials(server.id, "rok", "5f4dcc3b5aa765d61d8327deb882cf99"))
        return server
    }

    private fun place(uuid: String, serverId: String) = ServerPosition(
        bookUuid = uuid, serverId = serverId, timestamp = 1L, createdAt = null, updatedAt = null,
        locatorHref = "OEBPS/ch05.xhtml", locatorType = "application/xhtml+xml", locatorTitle = null,
        locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = 0.25,
        totalChapters = 20, totalDurationMs = null, totalProgression = 0.3, position = null,
    )

    private fun inGraph(test: suspend (Koin) -> Unit) {
        RealAppGraph().use { graph ->
            runBlocking {
                withTimeout(20_000) {
                    val users = graph.koin.get<UserRegistry>()
                    users.createProfile("a", "A", null)
                    users.setActiveProfile("a")
                    test(graph.koin)
                }
            }
        }
    }
}
