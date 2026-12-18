package com.retro99.parrot.di

import android.content.Context
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.usecase.SaveSavedItemsUseCase
import com.retro99.server.api.DropboxLocalCopy
import com.retro99.server.parrotcloud.DropboxBookScrubber
import com.retro99.server.parrotcloud.ParrotCloudSavedItemSync
import com.retro99.sync.domain.SyncMutationResponse
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.koin.core.Koin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DropboxSavedItemEvictionTest {
    @Test
    fun `a note edit after the download is evicted keeps the Dropbox chapter on a new client`() = withEbook { context, ebook ->
        val edit = withClient(context) { koin ->
            val repository = koin.get<SavedItemsRepository>()
            val save = koin.get<SaveSavedItemsUseCase>()
            val outbox = koin.get<SyncOutboxDatabase>()
            val sync = koin.get<ParrotCloudSavedItemSync>()
            val copies = koin.get<DropboxLocalCopy>()
            assertEquals(listOf(HREF), copies.readingOrder(BOOK))

            save(item())
            val first = prepareChange(koin)
            assertEquals("ch:0/1", payload(first).getValue("href").jsonPrimitive.content)
            sync.onAccepted(first, SyncMutationResponse(first.mutationId, "accepted", 1L, null, null))
            outbox.delete(first.mutationId)

            assertTrue(ebook.delete())
            assertNull(copies.readingOrder(BOOK))
            val original = assertNotNull(repository.get(ITEM))
            assertEquals(HREF, original.location.href)
            save(original.copy(note = "revised offline"))
            prepareChange(koin)
        }

        ebook.writeBytes(CatalogueTestEpub.BYTES)
        val (received, forwarded) = withClient(context) { koin ->
            val repository = koin.get<SavedItemsRepository>()
            assertNull(repository.get(ITEM))
            val change = JsonObject(payload(edit) + ("remote_revision" to JsonPrimitive(2)))
            koin.get<ParrotCloudSavedItemSync>().applyRemote(change)
            val received = assertNotNull(repository.get(ITEM))

            // A receiving client can also evict the file and edit the note before ever uploading it.
            assertTrue(ebook.delete())
            koin.get<SaveSavedItemsUseCase>()(received.copy(note = "revised on the second client"))
            received to prepareChange(koin)
        }

        assertEquals("revised offline", received.note)
        assertEquals(0.4, received.location.progression)
        assertEquals(
            "ch:0/1" to HREF,
            payload(edit).getValue("href").jsonPrimitive.content to received.location.href,
            "The edited wire reference and the new client chapter both need to survive.",
        )
        assertEquals("ch:0/1", payload(forwarded).getValue("href").jsonPrimitive.content)
        assertEquals("revised on the second client", payload(forwarded).getValue("note").jsonPrimitive.content)
    }

    @Test
    fun `the twin check the app resolves is the one that also knows a renamed twin by its file`() = withEbook { context, _ ->
        withClient(context) { koin ->
            assertTrue(koin.get<com.retro99.server.parrotcloud.DropboxTwinCheck>() is com.retro99.server.parrotcloud.DropboxTwinCheckImpl)
        }
    }

    @Test
    fun `an old upload cannot remember its chapter on a relocated saved item`() = withEbook { context, ebook ->
        withClient(context) { koin ->
            val repository = koin.get<SavedItemsRepository>()
            val save = koin.get<SaveSavedItemsUseCase>()
            val scrubber = koin.get<DropboxBookScrubber>()
            save(item())
            val prepared = prepare(koin)
            val stored = assertNotNull(repository.get(ITEM))
            val otherChapter = "OEBPS/other.xhtml"
            save(stored.copy(location = stored.location.copy(href = otherChapter)))

            assertEquals("ch:0/1", payload(scrubber.scrub(listOf(prepared)).single()).getValue("href").jsonPrimitive.content)
            koin.get<SyncOutboxDatabase>().delete(prepared.mutationId)
            assertTrue(ebook.delete())
            assertEquals("ch:none", payload(prepareChange(koin)).getValue("href").jsonPrimitive.content)
            assertEquals(otherChapter, repository.get(ITEM)?.location?.href)
        }
    }

    @Test
    fun `a remembered chapter stays with its own book and legacy items can still send unknown`() = withEbook { context, ebook ->
        withClient(context) { koin ->
            val repository = koin.get<SavedItemsRepository>()
            val save = koin.get<SaveSavedItemsUseCase>()
            val outbox = koin.get<SyncOutboxDatabase>()
            save(item())
            val original = prepareChange(koin)
            assertEquals("ch:0/1", payload(original).getValue("href").jsonPrimitive.content)
            outbox.delete(original.mutationId)

            val otherBook = "6eab63422d6546a59d57fb2973dd75dd"
            val stored = assertNotNull(repository.get(ITEM))
            save(stored.copy(book = stored.book.copy(key = "dropbox:$otherBook", uuid = otherBook)))
            assertTrue(ebook.delete())

            val changed = payload(prepareChange(koin))
            assertEquals("dropbox:$otherBook", changed.getValue("book_key").jsonPrimitive.content)
            assertEquals("ch:none", changed.getValue("href").jsonPrimitive.content)
            assertEquals(HREF, repository.get(ITEM)?.location?.href)
        }
    }

    @Test
    fun `an authoritative replacement invalidates the old chapter even after it is evicted`() = withEbook { context, ebook ->
        withClient(context) { koin ->
            koin.get<SaveSavedItemsUseCase>()(item())
            assertEquals("ch:0/1", payload(prepareChange(koin)).getValue("href").jsonPrimitive.content)

            ebook.writeBytes(CatalogueTestEpub.build(chapterFile = "other.xhtml"))
            assertEquals(listOf("OEBPS/other.xhtml"), koin.get<DropboxLocalCopy>().readingOrder(BOOK))
            assertEquals("ch:none", payload(prepareChange(koin)).getValue("href").jsonPrimitive.content)

            assertTrue(ebook.delete())
            assertEquals("ch:none", payload(prepareChange(koin)).getValue("href").jsonPrimitive.content)
        }
    }

    private fun withEbook(test: suspend (Context, File) -> Unit) = runBlocking {
        withTimeout(20_000) {
            val context = RuntimeEnvironment.getApplication()
            val ebook = File(context.filesDir, "ebooks/${BOOK}_ebook.epub")
            try {
                ebook.parentFile!!.mkdirs()
                ebook.writeBytes(CatalogueTestEpub.BYTES)
                test(context, ebook)
            } finally {
                ebook.delete()
            }
        }
    }

    private suspend fun prepareChange(koin: Koin) =
        koin.get<DropboxBookScrubber>().scrub(listOf(prepare(koin))).single()

    private suspend fun prepare(koin: Koin): SyncOutboxEntry {
        val outbox = koin.get<SyncOutboxDatabase>()
        outbox.bindUnassignedMutations(ACCOUNT)
        return koin.get<ParrotCloudSavedItemSync>().preparePush(outbox.getPending(ACCOUNT)).single()
    }

    private fun payload(entry: SyncOutboxEntry) = Json.parseToJsonElement(entry.payload).jsonObject

    private suspend fun <T> withClient(context: Context, test: suspend (Koin) -> T): T =
        RealAppGraph(edges = { single { context } }).use { graph ->
            val koin = graph.koin
            val profiles = koin.get<UserRegistry>()
            profiles.createProfile(PROFILE, "Dropbox fixture", null)
            profiles.setActiveProfile(PROFILE)
            koin.get<ProfileDatabaseSession>().withProfile(PROFILE) { test(koin) }
        }

    private fun item() = SavedItem(
        id = ITEM,
        book = SavedBookRef("dropbox:$BOOK", BOOK, "Device book title", "Device author"),
        type = SavedItemType.Highlight,
        location = SavedLocation(HREF, "application/xhtml+xml", 0.4, 0.4, null, "Device chapter title"),
        anchor = null,
        color = null,
        note = "original",
        audio = null,
        snippetPending = false,
        createdAt = Instant.parse("2026-11-20T10:00:00Z"),
        updatedAt = Instant.parse("2026-11-20T10:00:00Z"),
        remoteRevision = null,
    )

    private companion object {
        const val BOOK = "aeab63422d6546a59d57fb2973dd75dd"
        const val PROFILE = "dropbox-fixture"
        const val ACCOUNT = "fixture-account"
        const val ITEM = "11111111-1111-4111-8111-111111111111"
        const val HREF = "OEBPS/chapter1.xhtml"
    }
}
