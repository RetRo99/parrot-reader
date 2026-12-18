package com.retro99.parrot

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.parrot.lifecycle.AppVisibilityReporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class CloudBookStorageInitializerTest {
    private class Counting : CloudBookStorage {
        var reads = 0
        override val enabled: StateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun refresh() { reads++ }
    }

    @Test
    fun `the flag is read at start and again each time the app comes to the front`() = runTest {
        val storage = Counting()
        val visibility = AppVisibilityReporter(RecordingAnalytics())
        CloudBookStorageInitializer(storage, visibility, TestScope(StandardTestDispatcher(testScheduler))).initialize()
        testScheduler.advanceUntilIdle()
        assertEquals(1, storage.reads)

        visibility.onActivityStarted()
        testScheduler.advanceUntilIdle()
        assertEquals(2, storage.reads)

        visibility.onActivityStopped(isChangingConfigurations = false, isFinishing = false)
        testScheduler.advanceUntilIdle()
        visibility.onActivityStarted()
        testScheduler.advanceUntilIdle()
        assertEquals(3, storage.reads)
    }
}
