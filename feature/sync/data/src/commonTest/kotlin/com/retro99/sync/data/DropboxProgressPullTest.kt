package com.retro99.sync.data

import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.RemoteProgressSnapshot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The engine takes a place with no library book id (a Dropbox book's) unchanged: it lands in
 * `position` under the book key, for a book this device has not listed yet.
 */
class DropboxProgressPullTest {
    @Test
    fun `a pulled place for a book not listed yet lands in position under its book key`() = runTest {
        val positions = RecordingPositionDatabase()
        val engine = ProgressSyncEngine(RecordingOutboxDatabase(emptyList()), positions, RecordingWrites(), RecordingSyncedReading())

        engine.applyRemote(
            remote = pulled(),
            accountId = "account-1",
            identityResolver = ProgressIdentityResolver { ProgressIdentity(localBookUuid = KEY, libraryBookId = null) },
        )

        val stored = positions.localPositions.single()
        assertEquals(KEY, stored.bookUuid)
        assertNull(stored.libraryBookId)
        assertEquals(0.4, stored.totalProgression)
        assertEquals(7L, stored.remoteRevision)
        assertEquals("tablet", stored.sourceDeviceId)
    }

    private fun pulled() = RemoteProgressSnapshot(
        entityId = KEY, remoteBookId = KEY, libraryBookId = null, kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = 5L, createdAt = null, updatedAt = null,
            locator = ProgressLocator("c.xhtml", null, null, null, null),
            audioTimestampMs = null, chapterIndex = null, progression = 0.4, totalChapters = null,
            totalDurationMs = null, totalProgression = 0.4, position = null,
        ),
        version = "7", observedAt = "2026-11-03T10:00:00Z", marker = "7",
        sourceDevice = com.retro99.sync.domain.ProgressSourceDevice("tablet", "Tablet"),
    )

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
