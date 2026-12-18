package com.retro99.server.implementation.source

import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.PositionOrigin
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.SourceDeviceIdentity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Reading activity comes from the position path, only for this device's own forward reading. */
class ServerPositionPrepareActivityTest {
    private val activity = InMemoryPrepareActivity()
    private val source = ServerPositionLocalDataSource(
        positionDatabase = RecordingPositionDatabase(),
        databaseExecutor = DirectExecutor(),
        libraryBooksDatabase = NoLibraryBooks(),
        prepareActivityRecorder = PrepareActivityRecorder(
            activity,
            CoalescingOutbox(),
            object : InstallationDeviceIdentity {
                override fun getOrCreate() = SourceDeviceIdentity(id = "device", name = null)
                override fun selfReferenceName() = "This phone"
            },
        ),
    )

    @Test
    fun `opening a book and reading into the next chapter records it`() = runTest {
        source.savePosition(at("c2.xhtml", 1, 0.30))
        assertNull(activity.get("device", "book-1", "local"), "first open")
        source.savePosition(at("c2.xhtml", 1, 0.30))
        assertNull(activity.get("device", "book-1", "local"), "saved page")

        source.savePosition(at("c3.xhtml", 2, 0.35))

        val row = activity.get("device", "book-1", "local")!!
        assertEquals("c3.xhtml", row.chapterHref)
        assertEquals(listOf("c3.xhtml"), row.entered.map { it.chapterHref })
    }

    @Test
    fun `a place from another device or the positions panel records nothing`() = runTest {
        source.savePosition(at("c2.xhtml", 1, 0.30))

        source.savePosition(at("c3.xhtml", 2, 0.35).copy(origin = PositionOrigin.Remote))
        source.savePosition(at("c4.xhtml", 3, 0.40).copy(origin = PositionOrigin.Manual))

        assertNull(activity.get("device", "book-1", "local"))
    }

    @Test
    fun `catalogue reading is recorded under its server`() = runTest {
        source.savePositionWithSync(at("c2.xhtml", 1, 0.30).copy(serverId = "abs-1"), remoteAccountId = "abs-1")
        source.savePositionWithSync(at("c2.xhtml", 1, 0.31).copy(serverId = "abs-1"), remoteAccountId = "abs-1")

        assertEquals("c2.xhtml", activity.get("device", "book-1", "abs-1")?.chapterHref)
    }

    private fun at(href: String, chapterIndex: Int, totalProgression: Double) = ServerPosition(
        bookUuid = "book-1",
        serverId = "local",
        timestamp = 1L,
        createdAt = null,
        updatedAt = null,
        locatorHref = href,
        locatorType = "application/xhtml+xml",
        locatorTitle = null,
        locatorTarget = null,
        audioTimestampMs = null,
        chapterIndex = chapterIndex,
        progression = 0.5,
        totalChapters = null,
        totalDurationMs = null,
        totalProgression = totalProgression,
        position = null,
    )
}
