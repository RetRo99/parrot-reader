package com.retro99.parrot.di

import android.content.Context
import com.github.michaelbull.result.get
import com.retro99.base.book.BookFingerprintId
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.data.EpubMetadata
import com.retro99.books.data.source.ImportedFileCandidate
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookImportManager
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.parrotcloud.ParrotCloudLibraryMutationApplier
import com.retro99.sync.data.LibraryMutationSyncEngine
import com.retro99.sync.domain.BookIdReconciler
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.SyncChangePage
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.koin.core.Koin
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryRepairSyncTest {
    @Test
    fun `a stale fingerprint rename cannot revive the account book deleted elsewhere`() = withProfile { graph ->
        val books = graph.koin.get<LibraryBooksDatabase>()
        val original = BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace(PROFILE), ALGORITHM, HASH)
        books.upsertLibraryBook(
            LibraryBookEntity(
                libraryBookId = original,
                title = "Stale local book",
                sourceContentHash = HASH,
                sourceContentHashAlgorithm = ALGORITHM,
                addedAt = "2026-11-10T12:00:00Z",
            ),
        )

        val repair = linkAndRename(graph.koin, original)
        val target = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace(ACCOUNT), ALGORITHM, HASH)
        assertEquals(target, repair.entityId)
        assertNull(repair.baseRevision)
        val server = sendThroughConflict(graph.koin, repair)

        assertEquals(DELETED_AT, server.deletedAt, "the retry must not undo the remote deletion")
        assertEquals(listOf<Long?>(null), server.receivedBases)
        assertEquals(7L, assertNotNull(books.getLibraryBookById(target)).remoteRevision)
    }

    @Test
    fun `a file picked before account-link keeps its revival intent when renamed`() = withProfile { graph ->
        val original = importPickedFile(graph)
        val outbox = graph.koin.get<SyncOutboxDatabase>()
        val picked = outbox.getPendingIncludingUnassigned(ACCOUNT).single()
        assertEquals(JsonPrimitive(true), picked.revivalMarker(), "the file picker authorizes revival")

        val renamed = linkAndRename(graph.koin, original)

        assertEquals(JsonPrimitive(true), renamed.revivalMarker(), "renaming must keep the picker's intent")
        val server = sendThroughConflict(graph.koin, renamed)
        assertNull(server.deletedAt, "the deliberate import still revives the book")
        assertEquals(listOf(null, 7L), server.receivedBases)
    }

    @Test
    fun `a pre-upgrade picked EPUB keeps first-link revival over a cloud tombstone`() = withProfile { graph ->
        // Before the upgrade this path queued only the deterministic profile ID and file identity.
        val original = importPickedFile(graph, allowCloudRevival = false)
        assertEquals(BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace(PROFILE), ALGORITHM, HASH), original)
        val outbox = graph.koin.get<SyncOutboxDatabase>()
        val legacy = outbox.getPendingIncludingUnassigned(ACCOUNT).single()
        assertNull(legacy.cloudUserId)
        assertNull(legacy.baseRevision)
        assertNull(legacy.revivalMarker())

        val renamed = linkAndRename(graph.koin, original)
        assertNull(renamed.revivalMarker(), "legacy imports keep the original one-rebase policy")
        val server = sendThroughConflict(graph.koin, renamed)

        assertNull(server.deletedAt, "the first-link upgrade must preserve the previously picked import")
        assertEquals(listOf(null, 7L), server.receivedBases)
    }

    @Test
    fun `a pre-upgrade converted pick keeps first-link revival with its original fingerprint`() = withProfile { graph ->
        val storedEpubHash = "b".repeat(64)
        val original = importPickedFile(graph, allowCloudRevival = false, storedHash = storedEpubHash)
        assertEquals(BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace(PROFILE), ALGORITHM, HASH), original)
        assertEquals(HASH, graph.koin.get<LibraryBooksDatabase>().getLibraryBookById(original)?.sourceContentHash)
        assertEquals(storedEpubHash, graph.koin.get<DeviceFilesDatabase>().getDeviceFiles(original).single().contentHash)
        assertNull(graph.koin.get<SyncOutboxDatabase>().getPendingIncludingUnassigned(ACCOUNT).single().revivalMarker())

        val renamed = linkAndRename(graph.koin, original)
        val server = sendThroughConflict(graph.koin, renamed)

        assertNull(server.deletedAt, "an EPUB conversion must not lose the old picked import's first-link retry")
        assertNull(renamed.revivalMarker())
        assertEquals(listOf(null, 7L), server.receivedBases)
    }

    @Test
    fun `a pre-upgrade catalogue download keeps first-link revival`() = withProfile { graph ->
        val file = stageFixture(graph)
        val result = graph.koin.get<StagedBookImportManager>()
            .importStagedEpub(StagedBookFile(file.path, BookFileOrigin.CatalogueDownload))
        val original = assertNotNull(result.get()).libraryBookId
        val koin = graph.koin
        val book = assertNotNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(original))
        val localNamespace = BookFingerprintId.profileNamespace(PROFILE)
        assertEquals(BookFingerprintId.bookIdFor(localNamespace, ALGORITHM, assertNotNull(book.sourceContentHash)), original)
        assertEquals(
            DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD,
            koin.get<DeviceFilesDatabase>().getDeviceFiles(original).single().origin,
        )
        assertNull(koin.get<SyncOutboxDatabase>().getPendingIncludingUnassigned(ACCOUNT).single().revivalMarker())

        val renamed = linkAndRename(koin, original)
        val server = sendThroughConflict(koin, renamed)

        assertNull(server.deletedAt, "the catalogue import previously revived on first account link")
        assertNull(renamed.revivalMarker())
        assertEquals(listOf(null, 7L), server.receivedBases)
    }

    @Test
    fun `renaming never takes revival intent from an older or ineligible mutation`() = runBlocking {
        for (state in listOf("newer unmarked", "another account", "dispatched", "delete")) {
            withProfileGraph { graph ->
                val original = importPickedFile(graph)
                val outbox = graph.koin.get<SyncOutboxDatabase>()
                val picked = outbox.getPendingIncludingUnassigned(ACCOUNT).single()
                val latest = when (state) {
                    "newer unmarked" -> picked.copy(
                        mutationId = "$state-update",
                        payload = """{"library_book_id":"$original","remote_revision":null}""",
                    )
                    "another account" -> picked.copy(mutationId = "$state-update", cloudUserId = "other-test-account")
                    "delete" -> picked.copy(mutationId = "$state-update", operation = SyncOutboxEntry.OPERATION_DELETE)
                    else -> picked.copy(mutationId = "$state-update")
                }
                outbox.enqueue(latest)
                if (state == "dispatched") outbox.markDispatched(latest.mutationId)

                val renamed = linkAndRename(graph.koin, original)

                assertEquals(JsonPrimitive(false), renamed.revivalMarker(), state)
                val server = sendThroughConflict(graph.koin, renamed)
                assertEquals(DELETED_AT, server.deletedAt, state)
                assertEquals(listOf<Long?>(null), server.receivedBases, state)
            }
        }
    }

    @Test
    fun `startup copy staging keeps its old unmarked import payload`() = withProfile { graph ->
        val file = stageFixture(graph)
        val result = graph.koin.get<StagedBookImportManager>()
            .importStagedEpub(StagedBookFile(file.path, BookFileOrigin.Import))
        assertNotNull(result.get())

        val outbox = graph.koin.get<SyncOutboxDatabase>()
        assertNull(outbox.getPendingIncludingUnassigned(ACCOUNT).single().revivalMarker())
    }

    @Test
    fun `ambiguous old unmarked imports and their pending retries keep the shipped policy`() = withProfile { graph ->
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace(ACCOUNT), ALGORITHM, HASH)
        val legacy = SyncOutboxEntry.new(
            entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
            entityId = id,
            operation = SyncOutboxEntry.OPERATION_UPSERT,
            payload = """{"library_book_id":"$id","title":"Old import","remote_revision":null}""",
        )
        val outbox = graph.koin.get<SyncOutboxDatabase>()
        for (base in listOf(null, 7L)) {
            val entry = legacy.copy(baseRevision = base)
            outbox.enqueue(entry)
            outbox.bindUnassignedMutations(ACCOUNT)

            val server = sendThroughConflict(graph.koin, outbox.getPending(ACCOUNT).single())

            assertNull(server.deletedAt)
            assertEquals(if (base == null) listOf(null, 7L) else listOf(7L), server.receivedBases)
        }
    }

    private fun withProfile(test: suspend (RealAppGraph) -> Unit) = runBlocking { withProfileGraph(test) }

    private suspend fun withProfileGraph(test: suspend (RealAppGraph) -> Unit) {
        RealAppGraph(edges = { single<Context> { RuntimeEnvironment.getApplication() } }).use { graph ->
            val users = graph.koin.get<UserRegistry>()
            users.createProfile(PROFILE, "Test profile", null)
            users.setActiveProfile(PROFILE)
            graph.koin.get<ProfileDatabaseSession>().withProfile(PROFILE) { test(graph) }
        }
    }

    private fun stageFixture(graph: RealAppGraph): File =
        File(graph.stagingRoot, "Picked book.epub").apply { writeBytes(CatalogueTestEpub.BYTES) }

    private suspend fun importPickedFile(
        graph: RealAppGraph,
        allowCloudRevival: Boolean = true,
        storedHash: String = HASH,
    ): String {
        val file = stageFixture(graph)
        val picked = graph.koin.get<LibraryLocalSource>().addStagedFile(
            ImportedFileCandidate(
                stagedPath = file.path,
                mediaType = "ebook",
                fileSize = file.length(),
                contentHash = storedHash,
                contentHashAlgorithm = ALGORITHM,
                sourceContentHash = HASH,
                metadata = EpubMetadata("Picked book", null, null, null, false, null),
                allowCloudRevival = allowCloudRevival,
            ),
        )
        return assertNotNull(picked.get()).libraryBookId
    }

    private suspend fun linkAndRename(koin: Koin, original: String): SyncOutboxEntry {
        koin.get<CloudProfileLinkRepository>().link(PROFILE, ACCOUNT)
        koin.get<BookIdReconciler>().reconcile()
        assertNull(koin.get<LibraryBooksDatabase>().getLibraryBookById(original))
        val outbox = koin.get<SyncOutboxDatabase>()
        outbox.bindUnassignedMutations(ACCOUNT)
        return outbox.getPending(ACCOUNT).single().also { assertTrue(it.entityId != original) }
    }

    private suspend fun sendThroughConflict(koin: Koin, original: SyncOutboxEntry): DeletedBookServer {
        val server = DeletedBookServer(original.entityId)
        val engine = koin.get<LibraryMutationSyncEngine>()
        val applier = koin.get<ParrotCloudLibraryMutationApplier>()
        val outbox = koin.get<SyncOutboxDatabase>()
        engine.push(listOf(original), server, applier, cursor = null)
        val retry = outbox.getPending(ACCOUNT)
        if (retry.isNotEmpty()) engine.push(retry, server, applier, cursor = null)
        assertEquals(emptyList(), outbox.getPending(ACCOUNT))
        return server
    }

    private fun SyncOutboxEntry.revivalMarker() = Json.parseToJsonElement(payload).jsonObject["revive"]

    /** The relevant server contract: a null base conflicts and the exact revision can update a deleted row. */
    private class DeletedBookServer(private val bookId: String) : LibraryMutationSyncTransport {
        var deletedAt: String? = DELETED_AT
            private set
        val receivedBases = mutableListOf<Long?>()

        override suspend fun push(mutations: List<SyncMutationRequest>, cursor: String?): List<SyncMutationResponse> =
            mutations.map { mutation ->
                assertEquals(bookId, mutation.entityId)
                receivedBases += mutation.baseRevision
                if (mutation.baseRevision == 7L) {
                    deletedAt = null
                    SyncMutationResponse(mutation.mutationId, "accepted", 8L, null, null)
                } else {
                    SyncMutationResponse(
                        mutationId = mutation.mutationId,
                        status = "conflict",
                        revision = 7L,
                        payload = """{"library_book_id":"$bookId","title":"Deleted book","deleted_at":"$DELETED_AT"}""",
                        reason = null,
                    )
                }
            }

        override suspend fun pull(cursor: String?, limit: Int): SyncChangePage = error("Push only")
    }

    private companion object {
        const val PROFILE = "stale-phone"
        const val ACCOUNT = "11111111-2222-4333-8444-555555555555"
        const val ALGORITHM = "sha-256-v1"
        val HASH = "a".repeat(64)
        const val DELETED_AT = "2026-11-14T10:00:00Z"
    }
}
