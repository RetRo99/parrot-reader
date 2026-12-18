package com.retro99.server.parrotcloud

import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.RemoteProgressSnapshot
import com.retro99.sync.domain.SyncChange
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import com.retro99.sync.domain.SyncChangePage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ParrotCloudSyncPageAdapterTest {
    @Test
    fun unknownEntityDoesNotStopApplyingLaterChangesOrAdvanceCursorIncorrectly() = runTest {
        val adapter = ParrotCloudSyncPageAdapter(
            RecordingLibraryMutationTransport(mutableListOf()).apply {
                response = SyncChangePage(
                    changes = listOf(
                        SyncChange("future_entity", "{}", 1L),
                        SyncChange("library_book", "known", 2L),
                    ),
                    nextCursor = "2",
                    hasMore = false,
                )
            },
        )
        val applied = mutableListOf<String>()

        val page = adapter.fetchPage(
            cursor = "0",
            limit = 50,
            reportApplying = {},
            onLibraryMutationChange = { change ->
                if (change.entityType != "future_entity") applied += change.payload
            },
            onProgressChange = {},
        )

        assertEquals(listOf("known"), applied)
        assertEquals("2", page.nextCursor)
        assertEquals(2, page.changeCount)
    }

    @Test
    fun appliesLibraryMutationsBeforeProgressFromTheSamePage() = runTest {
        val events = mutableListOf<String>()
        val libraryMutationTransport = RecordingLibraryMutationTransport(events).apply {
            response = SyncChangePage(
                changes = listOf(
                    SyncChange(
                        entityType = "reading_position",
                        payload = READING_POSITION_PAYLOAD,
                        revision = 2L,
                    ),
                    SyncChange(
                        entityType = "library_book",
                        payload = "book",
                        revision = 1L,
                    ),
                ),
                nextCursor = "10",
                hasMore = false,
            )
        }
        val adapter = ParrotCloudSyncPageAdapter(libraryMutationTransport)
        val libraryMutationChanges = mutableListOf<String>()
        val progressChanges = mutableListOf<String>()

        val page = adapter.fetchPage(
            cursor = "7",
            limit = 50,
            reportApplying = { events += "apply" },
            onLibraryMutationChange = { change ->
                events += "library-change"
                libraryMutationChanges += change.payload
            },
            onProgressChange = { remote ->
                events += "progress-change"
                progressChanges += remote.remoteBookId
            },
        )

        assertEquals(
            listOf("library-pull", "apply", "library-change", "apply", "progress-change"),
            events,
        )
        assertEquals(listOf("book"), libraryMutationChanges)
        assertEquals(listOf("remote-book"), progressChanges)
        assertEquals(2, page.changeCount)
        assertEquals("10", page.nextCursor)
        assertEquals(false, page.hasMore)
        assertEquals("7", libraryMutationTransport.requestedCursor)
    }

    @Test
    fun onePullPerPageGivesTheLibraryAndTheProgressChanges() = runTest {
        // Both kinds come in one pull_sync_changes response: a second call for the same page
        // doubled a first sync's requests on an account with a long history (cloud-sync-stuck).
        val events = mutableListOf<String>()
        val adapter = ParrotCloudSyncPageAdapter(
            RecordingLibraryMutationTransport(events).apply {
                response = SyncChangePage(
                    changes = listOf(
                        SyncChange("library_book", "book", 1L),
                        SyncChange("reading_position", READING_POSITION_PAYLOAD, 2L),
                    ),
                    nextCursor = "9",
                    hasMore = true,
                )
            },
        )
        val progressChanges = mutableListOf<RemoteProgressSnapshot>()

        val page = adapter.fetchPage(
            cursor = "7",
            limit = 50,
            reportApplying = {},
            onLibraryMutationChange = {},
            onProgressChange = { remote -> progressChanges += remote },
        )

        assertEquals(listOf("library-pull"), events)
        assertEquals(listOf("remote-book"), progressChanges.map { it.remoteBookId })
        assertEquals("2", progressChanges.single().version)
        assertEquals(0.18, progressChanges.single().snapshot.progression)
        assertEquals(2, page.changeCount)
        assertEquals("9", page.nextCursor)
        assertEquals(true, page.hasMore)
    }

    @Test
    fun missingFeedCursorKeepsCurrentCursor() = runTest {
        val adapter = ParrotCloudSyncPageAdapter(
            RecordingLibraryMutationTransport(mutableListOf()).apply {
                response = SyncChangePage(emptyList(), nextCursor = null, hasMore = false)
            },
        )

        val page = adapter.fetchPage(
            cursor = "7",
            limit = 50,
            reportApplying = {},
            onLibraryMutationChange = {},
            onProgressChange = {},
        )

        assertEquals("7", page.nextCursor)
    }
}

private class RecordingLibraryMutationTransport(
    private val events: MutableList<String>,
) : LibraryMutationSyncTransport {
    var requestedCursor: String? = null
    var response = SyncChangePage(emptyList(), nextCursor = null, hasMore = false)

    override suspend fun push(
        mutations: List<SyncMutationRequest>,
        cursor: String?,
    ): List<SyncMutationResponse> = emptyList()

    override suspend fun pull(cursor: String?, limit: Int): SyncChangePage {
        requestedCursor = cursor
        events += "library-pull"
        return response
    }
}

private const val READING_POSITION_PAYLOAD = """{"position": {"bookUuid": "remote-book", "position": 5, "serverId": "parrot-cloud", "createdAt": "2026-10-20T11:17:07.028", "timestamp": 1792491437997, "updatedAt": "2026-10-20T11:17:17.997", "bookTimeMs": null, "cssSelector": "#pgepubid00002", "locatorHref": "OEBPS/chapter.html", "locatorType": "application/xhtml+xml", "progression": 0.18, "chapterIndex": null, "locatorTitle": null, "libraryBookId": "remote-book", "locatorTarget": null, "totalChapters": null, "remoteRevision": null, "totalDurationMs": null, "audioTimestampMs": null, "totalProgression": 0.0125}, "source_device": {"id": "device-1", "name": "Brave on macOS"}, "library_book_id": "remote-book"}"""
