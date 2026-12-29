package com.retro99.reader.domain.progress

import com.retro99.reader.domain.fakes.FakeReaderRepository
import com.retro99.reader.domain.fakes.FakeRepositoryProvider
import com.retro99.reader.domain.fakes.serverPosition
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemotePositionStoreTest {
    private val reader = FakeReaderRepository(serverId = "abs")
    private val store = RemotePositionStore(FakeRepositoryProvider(readers = listOf(reader)))

    @Test
    fun `many books are read together and each keeps its own place`() = runTest {
        reader.remote["a"] = serverPosition("a", "abs", totalProgression = 0.1)
        reader.remote["b"] = serverPosition("b", "abs", totalProgression = 0.2)

        store.refresh("abs", listOf("a", "b", "c"))

        assertEquals(0.1, store.get("a")?.totalProgression)
        assertEquals(0.2, store.get("b")?.totalProgression)
        assertNull(store.get("c"))
    }

    @Test
    fun `a book the server no longer has a place for is forgotten and a failed read keeps the last place`() = runTest {
        reader.remote["a"] = serverPosition("a", "abs", totalProgression = 0.1)
        reader.remote["b"] = serverPosition("b", "abs", totalProgression = 0.2)
        store.refresh("abs", listOf("a", "b"))

        reader.remote.remove("a")
        store.refresh("abs", listOf("a", "b"))
        assertNull(store.get("a"))
        assertEquals(0.2, store.get("b")?.totalProgression)

        reader.remoteFails = true
        store.refresh("abs", listOf("a", "b"))
        assertEquals(0.2, store.get("b")?.totalProgression)
    }
}
