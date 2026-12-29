package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Ok
import com.retro99.database.api.books.BookEntity
import com.retro99.database.api.books.BooksDatabase
import com.retro99.server.audiobookshelf.model.AudiobookshelfMeApiModel
import com.retro99.server.audiobookshelf.model.AudiobookshelfMediaProgressApiModel
import com.retro99.sync.data.ProgressSyncEngine
import com.retro99.sync.data.SyncBoundedPass
import com.retro99.sync.data.SyncOutboxPreflight
import com.retro99.sync.data.SyncPullEngine
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Audiobookshelf has no change feed: a whole-library sync reads every place, as Parrot Cloud's pull does. */
class AudiobookshelfResumePullTest {

    @Test
    fun `an app-resume sync brings another device's place for a book in the library`() = runTest {
        val positions = Positions(Listening(bookTimeMs = 20_000_000L))
        val client = RecordingNetworkClient(getResult = Ok(placesOnTheServer()))

        adapter(positions).execute(SyncRequest(reason = SyncTriggerReason.LIFECYCLE), client)

        assertEquals(listOf("GET:/api/me"), client.calls)
        // Only book-1 is in the library; book-2's place is not taken.
        assertEquals("book-1", positions.remote?.bookUuid)
        assertEquals(30_000_000L, positions.remote?.bookTimeMs)
    }

    @Test
    fun `an Audiobookshelf failure is its own issue and never the run's`() {
        val adapter = adapter(Positions(Listening(bookTimeMs = 0L)))
        assertTrue(adapter.isolatesFailures)
        assertEquals("audiobookshelf", adapter.id)
        assertEquals("Audiobookshelf", adapter.label)
    }

    @Test
    fun `a sync on the way to the background reads nothing`() = runTest {
        val positions = Positions(Listening(bookTimeMs = 20_000_000L))
        val client = RecordingNetworkClient(getResult = Ok(placesOnTheServer()))

        adapter(positions).execute(
            SyncRequest(reason = SyncTriggerReason.LIFECYCLE, urgency = SyncUrgency.URGENT),
            client,
        )

        assertEquals(emptyList(), client.calls)
        assertNull(positions.remote)
    }

    private fun placesOnTheServer() = AudiobookshelfMeApiModel(
        mediaProgress = listOf(
            AudiobookshelfMediaProgressApiModel(
                libraryItemId = "book-1",
                duration = 36_000.0,
                progress = 30_000.0 / 36_000.0,
                currentTime = 30_000.0, // read on another device after this one's place
                lastUpdate = 1_791_975_600_000L,
            ),
            AudiobookshelfMediaProgressApiModel(
                libraryItemId = "book-2",
                duration = 36_000.0,
                progress = 0.5,
                currentTime = 18_000.0,
                lastUpdate = 1_791_975_600_000L,
            ),
        ),
    )

    private fun adapter(positions: Positions, outbox: Outbox = Outbox()) = AudiobookshelfProgressSyncAdapter(
        syncOutboxPreflight = SyncOutboxPreflight(outbox),
        progressSyncEngine = ProgressSyncEngine(outbox, positions, unused(), unused()),
        syncBoundedPass = SyncBoundedPass(SyncPullEngine(unused())),
        serverRegistry = unused(),
        networkClientProvider = unused(),
        profileDatabaseSession = unused(),
        userRegistry = unused(),
        booksDatabase = library("book-1"),
        positionDatabase = positions,
        ebookReadingOrderSource = unused(),
    )
}

/** A library holding [uuids]; every other call answers null. */
private fun library(vararg uuids: String): BooksDatabase =
    Proxy.newProxyInstance(BooksDatabase::class.java.classLoader, arrayOf(BooksDatabase::class.java)) { _, method, args ->
        when (method.name) {
            "getBookByServerAndUuid" -> unused<BookEntity>().takeIf { _ -> args[1] in uuids }
            "toString" -> "library ${uuids.toList()}"
            "hashCode" -> 0
            "equals" -> false
            else -> null
        }
    } as BooksDatabase
