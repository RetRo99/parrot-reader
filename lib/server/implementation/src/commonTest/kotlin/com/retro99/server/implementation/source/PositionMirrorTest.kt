package com.retro99.server.implementation.source

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.server.api.PositionOutboxMirror
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.SourceDeviceIdentity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every way a place is saved tells the destinations with a queue of their own, once it is stored. */
class PositionMirrorTest {
    private val positions = RecordingPositionDatabase()
    private val told = mutableListOf<String>()

    private fun source(vararg mirrors: PositionOutboxMirror) = ServerPositionLocalDataSource(
        positionDatabase = positions,
        databaseExecutor = DirectExecutor(),
        libraryBooksDatabase = NoLibraryBooks(),
        prepareActivityRecorder = PrepareActivityRecorder(InMemoryPrepareActivity(), CoalescingOutbox()) {
            SourceDeviceIdentity(id = "device", name = null)
        },
        positionMirrors = mirrors.toList(),
    )

    @Test
    fun `a local save a Dropbox save and a server save each tell the mirror after the place is stored`() = runTest {
        val seenStored = mutableListOf<Boolean>()
        val mirror = PositionOutboxMirror { uuid -> told += uuid; seenStored += (positions.stored.containsKey(uuid)) }
        val source = source(mirror)

        source.savePosition(place("local-book", LOCAL_SERVER_ID))
        source.savePositionForBookKey(place("dropbox-key", "dropbox-device"))
        source.savePositionWithSync(place("storyteller-book", "st-1"), remoteAccountId = "st-1")
        source.savePosition(place("other-server-book", "abs-1"))

        assertEquals(listOf("local-book", "dropbox-key", "storyteller-book", "other-server-book"), told)
        assertEquals(listOf(true, true, true, true), seenStored)
    }

    @Test
    fun `without a mirror a save works as before`() = runTest {
        source().savePosition(place("local-book", LOCAL_SERVER_ID))

        assertEquals(1, positions.mutations.size)
    }

    private fun place(uuid: String, serverId: String) = ServerPosition(
        bookUuid = uuid, serverId = serverId, timestamp = 1L, createdAt = null, updatedAt = null,
        locatorHref = "OEBPS/ch05.xhtml", locatorType = "application/xhtml+xml", locatorTitle = null,
        locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = 0.25,
        totalChapters = 20, totalDurationMs = null, totalProgression = 0.3, position = null,
    )
}
