package com.retro99.sync.data

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.testing.InMemoryPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** QA-BUG-0349: two isolating destinations reporting at once must leave the newest problems stored, never an older write last. */
class SyncIssueStoreOrderTest {
    private class SlowFirstWrite(private val inner: Preferences) : Preferences by inner {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        private var first = true

        override fun putString(key: PreferencesKey, value: String) {
            if (key == PreferencesKey.SyncDestinationIssues && first) {
                first = false
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            inner.putString(key, value)
        }
    }

    @Test
    fun `a slow older write cannot land after a newer one`() {
        val preferences = SlowFirstWrite(InMemoryPreferences())
        val a = IsolatedDestination(null, label = "A sync", id = "a")
        val b = IsolatedDestination(null, label = "B sync", id = "b")
        val repository = SyncDataRepository(
            syncPass = ImmediateSyncPass(),
            executionContextProvider = RecordingContextProvider(),
            syncOutboxPreflight = SyncOutboxPreflight(RecordingOutbox()),
            destinations = listOf(a, b),
            preferences = preferences,
        )
        repository.observeDestinationIssues()

        val first = thread { a.report("A: refused") }
        assertTrue(preferences.entered.await(5, TimeUnit.SECONDS), "the first write started")
        val second = thread { b.report("B: refused") }
        Thread.sleep(300)
        preferences.release.countDown()
        first.join(5000)
        second.join(5000)

        assertEquals(mapOf("a" to "A: refused", "b" to "B: refused"), preferences.getObject<Map<String, String>>(PreferencesKey.SyncDestinationIssues))
    }
}
