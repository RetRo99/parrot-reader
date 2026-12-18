package com.retro99.server.dropbox

import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DropboxStateLocksTest {
    @Test
    fun temporarySourcesReleaseTheirLocks() = runTest {
        val state = DropboxStateStore(InMemoryPreferences()) { "profile" }

        repeat(50) { index ->
            val server = "temporary-$index"
            state.update(server) { it.copy(folderPath = "/books") }
            state.clear(server)
        }

        assertEquals(emptyList(), state.serverIds())
        assertEquals(0, state.lockCount())
    }

    @Test
    fun cancellingAWaiterKeepsTheLockForTheActiveWriter() = runTest {
        val state = DropboxStateStore(InMemoryPreferences()) { "profile" }
        val releaseWriter = CompletableDeferred<Unit>()
        val writer = launch {
            state.updateIf("held") {
                releaseWriter.await()
                it.copy(lastSyncMs = 1)
            }
        }
        runCurrent()
        val cancelled = launch { state.update("held") { error("cancelled operation acquired the lock") } }
        runCurrent()
        cancelled.cancelAndJoin()

        val next = launch { state.update("held") { it.copy(lastSyncMs = it.lastSyncMs + 1) } }
        runCurrent()
        assertFalse(next.isCompleted)
        assertEquals(1, state.lockCount())

        val other = launch { state.update("other") { it.copy(folderPath = "/other") } }
        runCurrent()
        assertTrue(other.isCompleted)

        releaseWriter.complete(Unit)
        writer.join()
        next.join()
        assertEquals(2L, state.get("held").lastSyncMs)
        assertEquals("/other", state.get("other").folderPath)
    }

    private fun DropboxStateStore.lockCount(): Int {
        val field = DropboxStateStore::class.java.getDeclaredField("locks").apply { isAccessible = true }
        return (field.get(this) as Map<*, *>).size
    }
}
