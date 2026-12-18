package com.retro99.parrot

import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.AutoBackupImportOutcome
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.usecase.ObserveSyncStatusUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class AutoBackupPromotionInitializerTest {

    @Test
    fun `a waiting book is tried at startup`() = runTest {
        // Given
        val coordinator = RecordingCoordinator()
        val statuses = MutableSharedFlow<SyncStatus>()

        // When
        initializer(coordinator, statuses).initialize()
        testScheduler.advanceUntilIdle()

        // Then
        assertEquals(1, coordinator.promotions)
    }

    @Test
    fun `a waiting book is tried again after every completed sync`() = runTest {
        // Given
        val coordinator = RecordingCoordinator()
        val statuses = MutableSharedFlow<SyncStatus>()
        initializer(coordinator, statuses).initialize()
        testScheduler.advanceUntilIdle()

        // When
        statuses.emit(SyncStatus.Running(com.retro99.sync.domain.SyncPhase.PULLING))
        statuses.emit(completed())
        statuses.emit(completed())
        testScheduler.advanceUntilIdle()

        // Then the start plus the two completions, and nothing for the running one
        assertEquals(3, coordinator.promotions)
    }

    private fun TestScope.initializer(
        coordinator: AutoBackupCoordinator,
        statuses: Flow<SyncStatus>,
    ) = AutoBackupPromotionInitializer(
        autoBackupCoordinator = coordinator,
        observeSyncStatusUseCase = ObserveSyncStatusUseCase(FakeSyncRepository(statuses)),
        scope = TestScope(StandardTestDispatcher(testScheduler)),
    )

    private fun completed() = SyncStatus.Completed(
        pushedCount = 1,
        pulledCount = 0,
        pendingCount = 0,
        completedAt = "2026-10-11T10:00:00Z",
    )

    private class RecordingCoordinator : AutoBackupCoordinator {
        var promotions = 0
        override suspend fun onBookImported(
            libraryBookId: String,
            mediaType: String,
        ): AutoBackupImportOutcome = AutoBackupImportOutcome.NotWanted

        override suspend fun promoteWaiting(): Int {
            promotions++
            return 0
        }

        override suspend fun forget(libraryBookId: String) = Unit
        override suspend fun waitingBookIds(): List<String> = emptyList()
    }
}

private class FakeSyncRepository(private val statuses: Flow<SyncStatus>) : SyncRepository {
    override suspend fun sync(): com.retro99.sync.domain.SyncResult =
        com.retro99.sync.domain.SyncResult.NotConfigured
    override fun observeStatus(): Flow<SyncStatus> = statuses
}
