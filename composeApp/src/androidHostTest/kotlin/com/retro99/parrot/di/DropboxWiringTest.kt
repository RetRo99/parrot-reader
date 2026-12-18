package com.retro99.parrot.di

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.auth.domain.usecase.LogoutUseCase
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.dropbox.DropboxStateStore
import com.retro99.server.api.ReaderRepositoryFactory
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.runBlocking
import android.content.Context
import org.junit.runner.RunWith
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A Dropbox book is read and its place saved on this device, through the app's real reader
 * factory. Dropbox has no place of its own to sync with, so nothing may throw for want of a reader.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DropboxWiringTest {
    // The reader's file downloader needs a Context, as in the app.
    private fun RealAppGraph.withContext() = apply {
        koin.loadModules(listOf(module { single<Context> { RuntimeEnvironment.getApplication() } }), allowOverride = true)
    }

    @Test
    fun `saving and reading the place in a Dropbox book through the real factory does not throw`() {
        RealAppGraph().withContext().use { graph ->
            runBlocking {
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val server = ServerConfig("dbx", "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0L)
                graph.koin.get<ProfileDatabaseSession>().withProfile("a") {
                    val reader = graph.koin.get<ReaderRepositoryFactory>().create(server)
                    assertEquals("dbx", reader.serverId)
                    val place = ServerPosition(
                        bookUuid = "book", serverId = "dbx", timestamp = 5L, createdAt = null, updatedAt = null,
                        locatorHref = "c1.xhtml", locatorType = "application/xhtml+xml", locatorTitle = null,
                        locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = 0.25,
                        totalChapters = null, totalDurationMs = null, totalProgression = 0.25, position = 1,
                    )
                    val saved = reader.saveLocalPositionWithSync("book", place)
                    assertTrue(saved.isOk, "save failed: ${saved.getError()}")
                    assertEquals(0.25, reader.getPosition("book").get()?.progression)
                    assertEquals("dbx", reader.getLocalPosition("book").get()?.serverId)
                    assertNull(reader.getRemotePosition("book").get())
                }
            }
        }
    }

    @Test
    fun `signing out of Parrot Cloud leaves a Dropbox server, its sign-in, rows and scan state alone`() {
        RealAppGraph().withContext().use { graph ->
            runBlocking {
                val koin = graph.koin
                val users = koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val registry = koin.get<ServerRegistry>()
                val cloud = registry.addServerWithId("cloud", "Parrot Cloud", ServerType.ParrotCloud, "https://cloud.example")
                val dropbox = registry.addServer("Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", listOf("dbid:one"))
                registry.saveCredentials(ServerCredentials(dropbox.id, "Dropbox", accessToken = "", refreshToken = "RT", expiresAt = null))
                koin.get<DropboxStateStore>().update(dropbox.id) { it.copy(folderPath = "/books", cursor = "c1", firstScanDone = true) }
                koin.get<ProfileDatabaseSession>().withProfile("a") {
                    koin.get<DropboxFilesDatabase>().apply(
                        dropbox.id,
                        listOf(DropboxFileEntity("u1", dropbox.id, "id:1", "r", "h", "/books/a.epub", 1, "a.epub", DropboxFileState.Present, false)),
                        emptyList(),
                    )
                }

                assertTrue(koin.get<LogoutUseCase>()(cloud.id).isOk)

                assertEquals(dropbox, registry.getServer(dropbox.id))
                assertEquals("RT", registry.getCredentials(dropbox.id)?.refreshToken)
                assertEquals("c1", koin.get<DropboxStateStore>().get(dropbox.id).cursor)
                val rows = koin.get<ProfileDatabaseSession>().withProfile("a") { koin.get<DropboxFilesDatabase>().getAll(dropbox.id) }
                assertEquals(listOf("u1"), rows.map { it.bookUuid })
            }
        }
    }

    @Test
    fun `the app answers for the device side of a Dropbox shelf, and a Dropbox download client is built`() {
        RealAppGraph().withContext().use { graph ->
            runBlocking {
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val device = graph.koin.get<com.retro99.server.dropbox.DropboxDevice>()
                assertNull(device.copyPath("never-downloaded"))
                // Forgetting prepared audio of a book that has none must not throw.
                graph.koin.get<ProfileDatabaseSession>().withProfile("a") { device.forgetPreparedAudio("never-downloaded") }
                val server = ServerConfig("dbx", "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0L)
                val client = graph.koin.get<com.retro99.server.api.ServerNetworkClientProvider>()
                assertEquals("dbx", client.create(server).serverId)
            }
        }
    }

    @Test
    fun `replacing a Dropbox file clears its linked translation targets`() {
        RealAppGraph(realDropboxDevice = true).withContext().use { graph ->
            runBlocking {
                val koin = graph.koin
                val users = koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val library = CopyKey(CopySource.Library, "library-book")
                val dropbox = CopyKey(CopySource.Storyteller, "dropbox-book")
                val preferences = koin.get<Preferences>()
                val ids = listOf(dropbox.id, library.id, "unrelated")
                ids.forEach { preferences.putString(PreferencesKey.BookLanguageTarget(it), "fr") }

                koin.get<ProfileDatabaseSession>().withProfile("a") {
                    assertTrue(koin.get<BookLinksRepository>().link(dropbox, library).isOk)
                    koin.get<com.retro99.server.dropbox.DropboxDevice>().forgetPreparedAudio(dropbox.id)
                }

                assertEquals(listOf(null, null, "fr"), ids.map { preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(it)) })
            }
        }
    }
}
