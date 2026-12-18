package com.retro99.reader.domain.usecase

import com.retro99.database.api.books.PositionEntity
import com.retro99.reader.domain.fakes.FakePositionDatabase
import com.retro99.reader.domain.fakes.StoredPosition
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Spec "A book already open": what reaches a screen that already has the book open. */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveArrivedPositionUseCaseTest {
    private val database = FakePositionDatabase()
    private val identity = InstallationDeviceIdentity { SourceDeviceIdentity("this-device", "This phone") }
    private val useCase = ObserveArrivedPositionUseCase(database, identity)
    private fun stored(percent: Double, origin: String = PositionEntity.ORIGIN_USER, device: String? = "tablet", generation: Long = 1L) =
        StoredPosition(
            bookUuid = "book", totalProgression = percent, position = (percent * 1000).toInt(),
            timestamp = 100L, observedAt = "2026-10-01T08:00:00Z", origin = origin,
            sourceDeviceId = device, localGeneration = generation, remoteRevision = 3L,
        )

    private fun kotlinx.coroutines.test.TestScope.collected(): List<PositionDomainModel> {
        val seen = mutableListOf<PositionDomainModel>()
        useCase("server", "book").onEach { seen += it }.launchIn(backgroundScope)
        return seen
    }

    @Test fun `a cloud copy further behind that arrives while open is reported`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.9))
        val seen = collected()
        database.upsertRemotePosition(stored(0.03, origin = PositionEntity.ORIGIN_REMOTE))
        assertEquals(listOf(0.03), seen.map { it.totalProgression })
    }

    @Test fun `what was there when the screen opened is not an arrival`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.9))
        database.upsertRemotePosition(stored(0.03, origin = PositionEntity.ORIGIN_REMOTE))
        val seen = collected()
        assertEquals(emptyList(), seen)
    }

    @Test fun `a clean download further ahead that replaced the local row is reported`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.03))
        val seen = collected()
        database.upsertPosition(stored(0.95, origin = PositionEntity.ORIGIN_REMOTE, generation = 2L))
        assertEquals(listOf(0.95), seen.map { it.totalProgression })
    }

    @Test fun `background sync starts after the initial positions and its immediate update is reported`() = runTest {
        database.upsertPosition(stored(0.3))
        database.upsertRemotePosition(stored(0.2, origin = PositionEntity.ORIGIN_REMOTE))
        val finishSync = CompletableDeferred<Unit>()
        val seen = mutableListOf<Double?>()
        useCase("server", "book", afterInitialPositions = {
            database.upsertPosition(stored(0.9, origin = PositionEntity.ORIGIN_REMOTE, generation = 2L))
            finishSync.await()
        }).onEach { seen += it.totalProgression }.launchIn(backgroundScope)

        runCurrent()

        assertEquals(listOf<Double?>(0.9), seen)
        finishSync.complete(Unit)
    }

    @Test fun `this device's own saves are not arrivals`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.03))
        val seen = collected()
        database.upsertPosition(stored(0.04, generation = 2L))
        assertEquals(emptyList(), seen)
    }

    @Test fun `this device's own upload coming back is not an arrival`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.9))
        val seen = collected()
        database.upsertRemotePosition(stored(0.8, origin = PositionEntity.ORIGIN_REMOTE, device = "this-device"))
        assertEquals(emptyList(), seen)
    }

    @Test fun `the same arrival twice is reported once`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.9))
        val seen = collected()
        database.upsertRemotePosition(stored(0.03, origin = PositionEntity.ORIGIN_REMOTE))
        database.upsertRemotePosition(stored(0.03, origin = PositionEntity.ORIGIN_REMOTE).copy(remoteRevision = 4L))
        assertEquals(1, seen.size)
    }

    @Test fun `the same place is no conflict - anything else is`() {
        val mine = stored(0.9).toPositionDomainModel("server")
        assertNull(arrivalConflict(mine, stored(0.9).copy(position = 903).toPositionDomainModel("server")))
        val conflict = assertNotNull(arrivalConflict(mine, stored(0.03).toPositionDomainModel("server")))
        assertEquals(0.9, conflict.localPosition.totalProgression)
        assertEquals(0.03, conflict.remotePosition.totalProgression)
        assertNotNull(arrivalConflict(mine, stored(0.99).toPositionDomainModel("server")))
    }

    @Test fun `a choice after more reading uses the stored row's current generation`() = runTest(UnconfinedTestDispatcher()) {
        database.upsertPosition(stored(0.9, generation = 7L))
        val candidates = ReadingProgressResult.Conflict(
            stored(0.9, generation = 4L).toPositionDomainModel("server"),
            stored(0.03).toPositionDomainModel("server"),
        )
        assertEquals(7L, useCase.withCurrentGeneration(candidates)?.localPosition?.localGeneration)
        database.deletePosition("book")
        assertNull(useCase.withCurrentGeneration(candidates))
    }
}
