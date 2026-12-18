package com.retro99.sync.data

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncPhaseReporter
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncScope
import com.retro99.sync.domain.SyncTriggerReason
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Opening a Dropbox book asks for `SyncScope.Books({book key})`. Parrot Cloud's pass (the shared
 * pass of `SyncDataRepository`) runs for every request while signed in and is never called while
 * signed out, whatever the scope: nothing leaves the device without Parrot Cloud.
 */
class DropboxBookSyncScopeTest {
    private val open = SyncRequest(
        reason = SyncTriggerReason.BOOK_OPEN,
        scope = SyncScope.Books(setOf(KEY)),
    )

    @Test
    fun `opening a Dropbox book reaches the Parrot Cloud pass when signed in`() = runTest {
        val pass = CountingPass()
        val repository = SyncDataRepository(pass, SignedInContext(), SyncOutboxPreflight(NoOutbox()))

        repository.requestSync(open)

        assertEquals(listOf(open), pass.requests)
    }

    @Test
    fun `opening a Dropbox book calls no Parrot Cloud pass when signed out`() = runTest {
        val pass = CountingPass()
        val repository = SyncDataRepository(pass, SignedOutContext(), SyncOutboxPreflight(NoOutbox()))

        val result = repository.requestSync(open)

        assertEquals(SyncResult.NotAuthenticated, result)
        assertTrue(pass.requests.isEmpty())
    }

    private class CountingPass : SyncPass {
        val requests = mutableListOf<SyncRequest>()
        override suspend fun execute(request: SyncRequest, context: SyncExecutionContext, reportPhase: SyncPhaseReporter): SyncResult {
            requests += request
            return SyncResult.Completed(pushedMutationCount = 0, pulledChangeCount = 0, pendingMutationCount = 0)
        }
    }

    private class SignedInContext : SyncExecutionContextProvider {
        override suspend fun <T> withPinnedContext(operation: suspend (SyncExecutionContext) -> T): SyncExecutionResult<T> =
            SyncExecutionResult.Ready(operation(SyncExecutionContext("profile", "account")))
    }

    private class SignedOutContext : SyncExecutionContextProvider {
        override suspend fun <T> withPinnedContext(operation: suspend (SyncExecutionContext) -> T): SyncExecutionResult<T> =
            SyncExecutionResult.NotAuthenticated
    }

    private class NoOutbox : SyncOutboxDatabase {
        override suspend fun enqueue(entry: SyncOutboxEntry) = Unit
        override suspend fun bindUnassignedMutations(cloudUserId: String) = Unit
        override suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry> = emptyList()
        override suspend fun getEligible(cloudUserId: String, now: String): List<SyncOutboxEntry> = emptyList()
        override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) = Unit
        override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) = Unit
        override suspend fun markDispatched(mutationId: String) = Unit
        override suspend fun markConflict(mutationId: String, error: String) = Unit
        override suspend fun delete(mutationId: String) = Unit
        override suspend fun deleteByEntityType(entityType: String) = Unit
        override suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) = Unit
        override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) = Unit
        override suspend fun clearAllData() = Unit
    }

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
