package com.retro99.saved.ui.selection

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.withSelectionMenuShortcutsLock
import com.retro99.preferences.testing.InMemoryPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SelectionShortcutWriteTest {
    @Test
    fun aCloudWriteWaitsForAnInProgressShortcutSwap() {
        val key = PreferencesKey.SelectionMenuShortcuts
        val prefs = InMemoryPreferences()
        val reading = CountDownLatch(1)
        val allowSave = CountDownLatch(1)
        val cloudAttempt = CountDownLatch(1)
        val cloudDone = CountDownLatch(1)
        val firstRead = AtomicBoolean(true)
        val editedPreferences = object : Preferences by prefs {
            override fun getStringOrNull(key: PreferencesKey): String? {
                val value = prefs.getStringOrNull(key)
                if (key == PreferencesKey.SelectionMenuShortcuts && firstRead.getAndSet(false)) {
                    reading.countDown()
                    check(allowSave.await(5, SECONDS))
                }
                return value
            }
        }
        val workers = Executors.newFixedThreadPool(2)
        try {
            val defaults = SelectionMenuConfig()
            val local = workers.submit {
                val proposed = defaults.shortcuts.map { if (it == SelectionShortcut.Copy) SelectionShortcut.Share else it }
                SelectionMenuSettings(editedPreferences).save(defaults, defaults.copy(shortcuts = proposed))
            }
            assertTrue(reading.await(5, SECONDS))
            val cloudRow = """["highlight","copy","lookup","share"]"""
            val cloud = workers.submit {
                cloudAttempt.countDown()
                withSelectionMenuShortcutsLock { prefs.putString(key, cloudRow) }
                cloudDone.countDown()
            }
            assertTrue(cloudAttempt.await(5, SECONDS))
            val wroteDuringSave = cloudDone.await(1, SECONDS)
            allowSave.countDown()
            local.get(5, SECONDS)
            cloud.get(5, SECONDS)

            assertFalse(wroteDuringSave)
            assertEquals(cloudRow, prefs.getStringOrNull(key))
        } finally {
            allowSave.countDown()
            workers.shutdownNow()
        }
    }
}
