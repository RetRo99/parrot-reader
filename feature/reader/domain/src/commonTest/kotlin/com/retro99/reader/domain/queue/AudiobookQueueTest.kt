package com.retro99.reader.domain.queue

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class AudiobookQueueTest {
    private val a = QueuedAudiobook("s", "a")
    private val b = QueuedAudiobook("s", "b")
    private val c = QueuedAudiobook("s", "c")
    private val preferences = InMemoryPreferences()
    private val users = FixedQueueProfile()
    private val queue = AudiobookQueue(preferences, users)

    @Test
    fun `add puts books at the end in order`() {
        queue.add(a); queue.add(b)
        assertEquals(listOf(a, b), queue.entries.value)
    }

    @Test
    fun `add leaves a book already queued where it is`() {
        queue.add(a); queue.add(b); queue.add(a)
        assertEquals(listOf(a, b), queue.entries.value)
    }

    @Test
    fun `play next puts the book first and moves one already queued`() {
        queue.add(a); queue.add(b)
        queue.playNext(b)
        assertEquals(listOf(b, a), queue.entries.value)
        queue.playNext(c)
        assertEquals(listOf(c, b, a), queue.entries.value)
    }

    /** Runs [midSave] once, right after the next put and before the queue records what it wrote. */
    private class MidSavePreferences(private val inner: InMemoryPreferences) : Preferences by inner {
        var midSave: (() -> Unit)? = null
        var onReadAfterMidSave: (() -> Unit)? = null
        var readsToSkip = 0
        override fun putString(key: PreferencesKey, value: String) {
            inner.putString(key, value)
            midSave?.let { hook -> midSave = null; hook() }
        }
        override fun getStringOrNull(key: PreferencesKey): String? {
            val value = inner.getStringOrNull(key)
            if (readsToSkip > 0) readsToSkip-- else onReadAfterMidSave?.let { hook -> onReadAfterMidSave = null; hook() }
            return value
        }
    }

    @Test
    fun `a change made while the collector reloads is not overwritten by the older stored list`() = runTest {
        val store = MidSavePreferences(InMemoryPreferences())
        val q = AudiobookQueue(store, FixedQueueProfile(), CoroutineScope(StandardTestDispatcher(testScheduler)))
        runCurrent()
        q.add(a)
        runCurrent()
        // The collector runs between the put of [a, b] and the queue noting it wrote it, and in the
        // middle of its reload a newer change (c to the front) lands.
        store.midSave = {
            store.readsToSkip = 1 // the collector's own look at the stored value
            store.onReadAfterMidSave = { q.playNext(c) }
            runCurrent()
        }
        q.add(b)
        runCurrent()
        assertEquals(listOf(c, a, b), q.entries.value)
        assertEquals(listOf(c, a, b), AudiobookQueue(store, FixedQueueProfile()).entries.value)
    }

    @Test
    fun `the playing book is not queued`() {
        queue.add(a, playing = a)
        queue.playNext(a, playing = a)
        assertEquals(emptyList(), queue.entries.value)
    }

    @Test
    fun `books on different servers are different entries`() {
        queue.add(a); queue.add(QueuedAudiobook("other", "a"))
        assertEquals(2, queue.entries.value.size)
    }

    @Test
    fun `move reorders and ignores places outside the queue`() {
        queue.add(a); queue.add(b); queue.add(c)
        queue.move(2, 0)
        assertEquals(listOf(c, a, b), queue.entries.value)
        queue.move(0, 1)
        assertEquals(listOf(a, c, b), queue.entries.value)
        queue.move(0, 3); queue.move(-1, 0); queue.move(1, 1)
        assertEquals(listOf(a, c, b), queue.entries.value)
    }

    @Test
    fun `remove and clear`() {
        queue.add(a); queue.add(b); queue.add(c)
        queue.remove(b)
        assertEquals(listOf(a, c), queue.entries.value)
        queue.clear()
        assertEquals(emptyList(), queue.entries.value)
    }

    @Test
    fun `a new queue on the same preferences has the same books in order`() {
        queue.add(a); queue.add(b); queue.playNext(c)
        assertEquals(listOf(c, a, b), AudiobookQueue(preferences, users).entries.value)
        queue.remove(c)
        assertEquals(listOf(a, b), AudiobookQueue(preferences, users).entries.value)
    }

    @Test
    fun `unreadable stored data is an empty queue`() {
        preferences.putString(com.retro99.preferences.api.PreferencesKey.AudiobookQueue("default"), "not json")
        assertEquals(emptyList(), AudiobookQueue(preferences, users).entries.value)
    }

    @Test
    fun `a store that refuses writes does not stop the queue`() {
        preferences.failWrites = true
        queue.add(a)
        assertEquals(listOf(a), queue.entries.value)
    }

    @Test
    fun `each profile has its own queue and switching shows the other one`() = runTest {
        val queue = AudiobookQueue(preferences, users, backgroundScope)
        queue.add(a)
        users.id.value = "kid"
        runCurrent()
        assertEquals(emptyList(), queue.entries.value)
        queue.add(b)
        users.id.value = "default"
        runCurrent()
        assertEquals(listOf(a), queue.entries.value)
        users.id.value = "kid"
        runCurrent()
        assertEquals(listOf(b), queue.entries.value)
    }

    @Test
    fun `a profile's queue is stored apart and survives a restart`() = runTest {
        users.id.value = "kid"
        AudiobookQueue(preferences, users, backgroundScope).add(c)
        assertEquals(listOf(c), AudiobookQueue(preferences, users, backgroundScope).entries.value)
        users.id.value = "default"
        assertEquals(emptyList(), AudiobookQueue(preferences, users, backgroundScope).entries.value)
    }

    @Test
    fun `books of removed servers leave the queue and others stay`() {
        queue.add(a); queue.add(QueuedAudiobook("gone", "x")); queue.add(b); queue.add(QueuedAudiobook("gone2", "y"))
        queue.removeServers(setOf("gone", "gone2"))
        assertEquals(listOf(a, b), queue.entries.value)
        assertEquals(listOf(a, b), AudiobookQueue(preferences, users).entries.value)
    }

    @Test
    fun `a queue Parrot Cloud stores from another phone replaces the one shown`() = runTest {
        val shown = AudiobookQueue(preferences, users, backgroundScope)
        runCurrent()
        shown.add(a)
        runCurrent()
        assertEquals(listOf(a), shown.entries.value)

        preferences.putString(PreferencesKey.AudiobookQueue("default"), """[{"serverId":"s","bookUuid":"z"}]""")
        runCurrent()

        assertEquals(listOf(QueuedAudiobook("s", "z")), shown.entries.value)
        shown.add(b)
        runCurrent()
        assertEquals(listOf(QueuedAudiobook("s", "z"), b), shown.entries.value)
    }
}
