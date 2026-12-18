package com.retro99.reader.domain.queue

import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookQueueCleanupTest {
    private val signedIn = mapOf("abs" to true, "cloud" to true, "local" to true)

    @Test
    fun `a server that is gone is reported`() {
        assertEquals(setOf("abs"), serversGone(signedIn, signedIn - "abs"))
    }

    @Test
    fun `a server that was signed in and is not any more is reported`() {
        assertEquals(setOf("cloud"), serversGone(signedIn, signedIn + ("cloud" to false)))
    }

    @Test
    fun `a server that was never signed in and a new one are not reported`() {
        assertEquals(emptySet(), serversGone(mapOf("opds" to false), mapOf("opds" to false, "new" to true)))
        assertEquals(emptySet(), serversGone(emptyMap(), signedIn))
    }

    @Test
    fun `signing back in reports nothing`() {
        assertEquals(emptySet(), serversGone(mapOf("abs" to false), mapOf("abs" to true)))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the queue loses the books of a removed server and of a signed out one`() = runTest {
        val queue = AudiobookQueue(InMemoryPreferences(), FixedQueueProfile())
        val kept = QueuedAudiobook("local", "k")
        queue.add(QueuedAudiobook("abs", "a")); queue.add(kept); queue.add(QueuedAudiobook("cloud", "c"))
        val states = MutableSharedFlow<Map<String, Boolean>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { followServers(states, onGone = queue::removeServers) }
        states.emit(signedIn)
        states.emit(signedIn - "abs")
        assertEquals(listOf(kept, QueuedAudiobook("cloud", "c")), queue.entries.value)
        states.emit((signedIn - "abs") + ("cloud" to false))
        assertEquals(listOf(kept), queue.entries.value)
    }

    @Test
    fun `the first list of servers is only a baseline even an empty one at start`() = runTest {
        val gone = mutableListOf<Set<String>>()
        followServers(flowOf(emptyMap(), signedIn)) { gone += it }
        assertEquals(emptyList(), gone)
    }

    @Test
    fun `a server that disappears later is handed on`() = runTest {
        val gone = mutableListOf<Set<String>>()
        followServers(flowOf(signedIn, signedIn - "abs", signedIn - "abs")) { gone += it }
        assertEquals(listOf(setOf("abs")), gone)
    }

    @Test
    fun `at start the books of a server that is not in the list are handed on`() = runTest {
        val gone = mutableListOf<Set<String>>()
        followServers(flowOf(signedIn), queuedServers = { setOf("abs", "removed-while-closed") }) { gone += it }
        assertEquals(listOf(setOf("removed-while-closed")), gone)
    }

    @Test
    fun `an empty first list empties the queue of books whose server is gone`() = runTest {
        val gone = mutableListOf<Set<String>>()
        followServers(flowOf(emptyMap()), queuedServers = { setOf("abs") }) { gone += it }
        assertEquals(listOf(setOf("abs")), gone)
    }

    @Test
    fun `an empty first list with nothing queued hands nothing on`() = runTest {
        val gone = mutableListOf<Set<String>>()
        followServers(flowOf(emptyMap())) { gone += it }
        assertEquals(emptyList(), gone)
    }

    @Test
    fun `a deleted profile is handed on and the first list is only a baseline`() = runTest {
        val gone = mutableListOf<Set<String>>()
        followProfiles(flowOf(setOf("a", "b"), setOf("a"), setOf("a")), { gone += it })
        assertEquals(listOf(setOf("b")), gone)
    }

    @Test
    fun `forgetting a profile removes its stored queue and keeps the others`() {
        val preferences = InMemoryPreferences()
        val gone = AudiobookQueue(preferences, FixedQueueProfile("gone"))
        val kept = AudiobookQueue(preferences, FixedQueueProfile("kept"))
        gone.add(QueuedAudiobook("abs", "a"))
        kept.add(QueuedAudiobook("abs", "b"))
        AudiobookQueue.forgetProfiles(preferences, setOf("gone"))
        assertEquals(emptyList(), AudiobookQueue(preferences, FixedQueueProfile("gone")).entries.value)
        assertEquals(listOf(QueuedAudiobook("abs", "b")), AudiobookQueue(preferences, FixedQueueProfile("kept")).entries.value)
    }
}
