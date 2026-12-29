package com.retro99.parrot.di

import android.content.Context
import com.retro99.auth.domain.usecase.LogoutUseCase
import com.retro99.auth.domain.usecase.BulkCloudLogout
import com.retro99.auth.domain.usecase.BulkLogoutTarget
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.model.BookType
import com.retro99.cloud.implementation.CloudConfiguration
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudPendingChangesRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.usecase.SignInCloudAccountUseCase
import com.retro99.cloudaccount.domain.usecase.SignOutCloudAccountUseCase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.database.api.reader.toReaderSettingsMutation
import com.retro99.database.api.saved.SavedItemsDatabase
import com.retro99.database.api.statistics.ReadingSessionDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.parrotcloud.ParrotCloudReaderSettingsSync
import com.retro99.server.parrotcloud.ParrotCloudReadingSessionSyncService
import com.retro99.server.parrotcloud.ParrotCloudSavedItemSync
import com.retro99.statistics.domain.usecase.SaveReadingSessionUseCase
import com.retro99.user.api.UserRegistry
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.koin.core.Koin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudSignOutRetainedChangesTest {
    @Test
    fun `cloud sign out keeps unsent reading history on the profile`() = withProfile { koin, _ ->
        assertReadingHistorySurvivesSignOut(koin) {
            koin.get<SignOutCloudAccountUseCase>()()
        }
    }

    @Test
    fun `sign out of everything keeps unsent reading history on the profile`() = withProfile { koin, _ ->
        val registry = koin.get<ServerRegistry>()
        registry.addServerWithId(
            PARROT_CLOUD_SERVER_ID, "Parrot Cloud", ServerType.ParrotCloud, koin.get<CloudConfiguration>().supabaseUrl,
        )
        assertTrue(registry.isAuthenticated(PARROT_CLOUD_SERVER_ID))

        assertReadingHistorySurvivesSignOut(koin) {
            assertTrue(koin.get<LogoutUseCase>().logoutAll().isOk)
        }
    }

    @Test
    fun `sign out of everything ends a Cloud session without a registered Cloud server`() = withProfile { koin, _ ->
        val registry = koin.get<ServerRegistry>()
        assertNull(registry.getServer(PARROT_CLOUD_SERVER_ID))

        assertReadingHistorySurvivesSignOut(koin) {
            assertTrue(koin.get<LogoutUseCase>().logoutAll().isOk)
        }
    }

    @Test
    fun `a stale confirmation leaves the current Cloud account signed in`() = withProfile { koin, _ ->
        val auth = koin.get<CloudAccountRepository>()
        val logout = koin.get<LogoutUseCase>()
        assertFailsWith<IllegalStateException> {
            logout.logoutAll(BulkLogoutTarget(PROFILE, "old-account")) {
                throw AssertionError("A stale confirmation must fail before stopping playback or clearing data")
            }
        }
        assertEquals(ACCOUNT, assertIs<CloudAuthState.SignedIn>(auth.currentAuthState()).account.id)
    }

    @Test
    fun `profile switch cancels bulk sign-out before switching context`() = withProfile { koin, _ ->
        val users = koin.get<UserRegistry>()
        val cloudLogout = koin.get<BulkCloudLogout>()
        users.createProfile("other-profile", "Other profile", null)
        val accounts = koin.get<CloudAccountRepository>()
        repeat(50) {
            // Switching back to PROFILE restores its session in the background too; target() refuses while that runs (QA-BUG-3180).
            accounts.observeAuthState().first { it != CloudAuthState.RestoringSession }
            val target = cloudLogout.target()
            val cleaning = CompletableDeferred<Unit>()

            coroutineScope {
                val signOut = launch {
                    cloudLogout.finish(target) {
                        cleaning.complete(Unit)
                        awaitCancellation()
                    }
                }
                cleaning.await()
                users.setActiveProfile("other-profile")
                assertTrue(signOut.isCancelled)
                assertEquals("other-profile", users.getActiveProfileId())
            }

            assertFailsWith<IllegalStateException> { koin.get<LogoutUseCase>().logoutAll(target) }
            users.setActiveProfile(PROFILE)
            val auth = koin.get<CloudAccountRepository>().restoreSession(PROFILE)
            assertEquals(ACCOUNT, assertIs<CloudAuthState.SignedIn>(auth).account.id)
        }
    }

    @Test
    fun `a registered Cloud session signs out once even if bulk logout is retried`() {
        val remoteSignOuts = AtomicInteger()
        withProfile(remoteSignOuts) { koin, _ ->
            val registry = koin.get<ServerRegistry>()
            registry.addServerWithId(
                PARROT_CLOUD_SERVER_ID, "Parrot Cloud", ServerType.ParrotCloud, koin.get<CloudConfiguration>().supabaseUrl,
            )
            val logout = koin.get<LogoutUseCase>()
            assertTrue(logout.logoutAll().isOk)
            assertEquals(1, remoteSignOuts.get())
            assertTrue(logout.logoutAll().isOk)
            assertEquals(1, remoteSignOuts.get())
        }
    }

    private suspend fun assertReadingHistorySurvivesSignOut(koin: Koin, signOut: suspend () -> Unit) {
        val auth = koin.get<CloudAccountRepository>()
        assertEquals(ACCOUNT, assertIs<CloudAuthState.SignedIn>(auth.currentAuthState()).account.id)

        val start = Instant.parse("2026-11-21T10:00:00Z")
        koin.get<LibraryBooksDatabase>().upsertLibraryBook(
            LibraryBookEntity(BOOK, "Reading history fixture", addedAt = start.toString(), remoteRevision = 1),
        )
        assertTrue(koin.get<SaveReadingSessionUseCase>()(
            bookUuid = BOOK,
            bookTitle = "Reading history fixture",
            bookType = BookType.EBOOK,
            startTime = start.toEpochMilliseconds(),
            endTime = start.toEpochMilliseconds() + 60_000L,
            durationMs = 60_000L,
            pagesRead = 3,
            startProgression = 0.25,
            endProgression = 0.5,
        ).isOk)
        val sessions = koin.get<ReadingSessionDatabase>()
        val before = sessions.getSessionsByBookUuid(BOOK).single()
        assertEquals(60_000L, before.durationMs)

        koin.get<ParrotCloudReadingSessionSyncService>().enqueueNewSessions(ACCOUNT)
        val outbox = koin.get<SyncOutboxDatabase>()
        suspend fun readingMutations() =
            outbox.getPending(ACCOUNT).filter { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_SESSION }
        val unsent = readingMutations().single()
        assertEquals(SyncOutboxEntry.STATE_PENDING, unsent.state)

        signOut()

        assertEquals(CloudAuthState.SignedOut, auth.currentAuthState())
        assertEquals(listOf(before), sessions.getSessionsByBookUuid(BOOK))
        assertEquals(listOf(unsent), readingMutations())
    }

    @Test
    fun `the preserved local setting still shields it from the same account pull after sign out`() = withProfile { koin, _ ->
        val settings = koin.get<ReaderSettingsDatabase>()
        val outbox = koin.get<SyncOutboxDatabase>()
        val sync = koin.get<ParrotCloudReaderSettingsSync>()
        val local = ReaderSettingsEntity("font_size", "22", remoteRevision = null, deletedAt = null)
        val mutation = local.toReaderSettingsMutation(ACCOUNT)
        val entry = assertNotNull(mutation.outboxEntry)
        settings.upsertSettingsWithMutations(listOf(mutation))
        outbox.markConflict(entry.mutationId, "held")
        val parked = outbox.getPending(ACCOUNT).single()
        assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, parked.state)
        assertEquals(0, koin.get<CloudPendingChangesRepository>().get(ACCOUNT).signOutLossCount)

        signOutAndReturn(koin)
        assertEquals(listOf(parked), outbox.getPending(ACCOUNT))

        sync.applyRemote(Json.parseToJsonElement("""{"setting_key":"font_size","value":28}"""), 5, ACCOUNT)
        sync.enqueueUnsynced(ACCOUNT)
        assertEquals(local, settings.getAll().single())
        assertEquals(listOf(parked), outbox.getPending(ACCOUNT))
    }

    @Test
    fun `a same account saved item follows the timestamp rule after sign out`() = withProfile { koin, _ ->
        val items = koin.get<SavedItemsDatabase>()
        val outbox = koin.get<SyncOutboxDatabase>()
        val sync = koin.get<ParrotCloudSavedItemSync>()
        val localTime = Instant.parse("2026-11-18T10:00:00Z")
        koin.get<SavedItemsRepository>().save(
            listOf(
                SavedItem(
                    id = ITEM,
                    book = SavedBookRef("storyteller:fixture", "fixture", null, null),
                    type = SavedItemType.Highlight,
                    location = SavedLocation("chapter.xhtml", null, null, null, null, null),
                    anchor = null,
                    color = null,
                    note = "local note",
                    audio = null,
                    snippetPending = false,
                    createdAt = localTime,
                    updatedAt = localTime,
                    remoteRevision = null,
                ),
            ),
        )
        assertNull(assertNotNull(items.get(ITEM)).remoteRevision)
        outbox.bindUnassignedMutations(ACCOUNT)
        val entry = outbox.getPending(ACCOUNT).single()
        outbox.markConflict(entry.mutationId, "library_book_never_landed")
        val parked = outbox.getPending(ACCOUNT).single()
        assertEquals(0, koin.get<CloudPendingChangesRepository>().get(ACCOUNT).signOutLossCount)

        signOutAndReturn(koin)
        sync.enqueueUnsynced(ACCOUNT)
        assertEquals(listOf(parked), outbox.getPending(ACCOUNT))
        sync.applyRemote(itemPayload("older remote note", "2026-11-17T10:00:00Z", revision = 4))
        assertEquals("local note", items.get(ITEM)?.note)
        sync.applyRemote(itemPayload("newer remote note", "2026-11-19T10:00:00Z", revision = 5))
        assertEquals("newer remote note", items.get(ITEM)?.note)
        assertEquals(5L, items.get(ITEM)?.remoteRevision)
        assertEquals(listOf(parked), outbox.getPending(ACCOUNT))
        sync.applyRemote(itemPayload(null, "2026-11-20T10:00:00Z", revision = 6, deleted = true))
        assertEquals("2026-11-20T10:00:00Z", items.get(ITEM)?.deletedAt)
    }

    @Test
    fun `an old setting without an outbox entry yields to the same account cloud value`() = withProfile { koin, _ ->
        val settings = koin.get<ReaderSettingsDatabase>()
        val outbox = koin.get<SyncOutboxDatabase>()
        val sync = koin.get<ParrotCloudReaderSettingsSync>()
        settings.upsertSettings(listOf(ReaderSettingsEntity("font_size", "22", remoteRevision = null, deletedAt = null)))
        assertEquals(emptyList(), outbox.getPending(ACCOUNT))

        signOutAndReturn(koin)
        sync.applyRemote(Json.parseToJsonElement("""{"setting_key":"font_size","value":28}"""), 5, ACCOUNT)
        sync.enqueueUnsynced(ACCOUNT)

        assertEquals(ReaderSettingsEntity("font_size", "28", remoteRevision = 5, deletedAt = null), settings.getAll().single())
        assertEquals(emptyList(), outbox.getPending(ACCOUNT))
    }

    @Test
    fun `a different account cannot enter the linked profile after sign out`() = withProfile { koin, account ->
        koin.get<SignOutCloudAccountUseCase>()()
        account.set("different-account")

        assertFailsWith<CloudAccountException.ProfileAlreadyLinked> {
            koin.get<SignInCloudAccountUseCase>()("fixture@example.test", "unused")
        }
        assertEquals(ACCOUNT, koin.get<CloudProfileLinkRepository>().getForLocalProfile(PROFILE)?.cloudUserId)
    }

    private suspend fun signOutAndReturn(koin: Koin) {
        koin.get<SignOutCloudAccountUseCase>()()
        assertEquals(ACCOUNT, koin.get<CloudProfileLinkRepository>().getForLocalProfile(PROFILE)?.cloudUserId)
        assertEquals(ACCOUNT, koin.get<SignInCloudAccountUseCase>()("fixture@example.test", "unused").id)
    }

    private fun withProfile(
        remoteSignOuts: AtomicInteger = AtomicInteger(),
        test: suspend (Koin, AtomicReference<String>) -> Unit,
    ) {
        val account = AtomicReference(ACCOUNT)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/auth/v1/token") { exchange ->
                val body = """
                    {"access_token":"fixture-access","refresh_token":"fixture-refresh","expires_in":3600,
                    "token_type":"bearer","user":{"id":"${account.get()}","aud":"authenticated","email":"fixture@example.test"}}
                """.trimIndent().toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            createContext("/auth/v1/logout") { exchange ->
                remoteSignOuts.incrementAndGet()
                exchange.sendResponseHeaders(204, -1)
                exchange.close()
            }
            start()
        }
        try {
            val context = RuntimeEnvironment.getApplication()
            val initializer = Class.forName("com.russhwolf.settings.SettingsInitializer").getDeclaredConstructor().newInstance()
            initializer.javaClass.getMethod("create", Context::class.java).invoke(initializer, context)
            RealAppGraph(edges = {
                single<Context> { context }
                single { CloudConfiguration("http://127.0.0.1:${server.address.port}", "test-key") }
            }).use { graph ->
                runBlocking {
                    withTimeout(20_000) {
                        val koin = graph.koin
                        val users = koin.get<UserRegistry>()
                        users.createProfile(PROFILE, "Test profile", null)
                        users.setActiveProfile(PROFILE)
                        koin.get<CloudProfileLinkRepository>().link(PROFILE, ACCOUNT)
                        assertEquals(ACCOUNT, koin.get<SignInCloudAccountUseCase>()("fixture@example.test", "unused").id)
                        test(koin, account)
                    }
                }
            }
        } finally {
            server.stop(0)
        }
    }

    private fun itemPayload(note: String?, updatedAt: String, revision: Long? = null, deleted: Boolean = false) =
        Json.parseToJsonElement(
            """
            {"item_id":"$ITEM","book_key":"storyteller:fixture","type":"highlight","href":"chapter.xhtml",
             "note":${note?.let { "\"$it\"" }},"updated_at":"$updatedAt","remote_revision":$revision,
             "deleted_at":${if (deleted) "\"$updatedAt\"" else "null"}}
            """.trimIndent(),
        )

    private companion object {
        const val PROFILE = "test-profile"
        const val ACCOUNT = "test-account"
        const val ITEM = "11111111-1111-4111-8111-111111111111"
        const val BOOK = "bbbbbbbb-0000-4000-8000-000000000001"
    }
}
