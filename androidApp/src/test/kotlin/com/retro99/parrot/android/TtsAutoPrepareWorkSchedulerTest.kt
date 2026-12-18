package com.retro99.parrot.android

import androidx.work.NetworkType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking

class TtsAutoPrepareWorkSchedulerTest {
    @Test
    fun `nothing runs when not charging and storage is low without requiring a network`() {
        val constraints = automaticPreparationWorkRequest().workSpec.constraints

        assertEquals(true, constraints.requiresCharging())
        assertEquals(true, constraints.requiresStorageNotLow())
        assertEquals(NetworkType.NOT_REQUIRED, constraints.requiredNetworkType)
    }

    @Test
    fun `switching on starts one Worker, the periodic one waits out its first period`() {
        val periodic = automaticPreparationPeriodicWorkRequest().workSpec

        assertEquals(15 * 60_000L, periodic.initialDelay)
        assertEquals(0L, automaticPreparationWorkRequest().workSpec.initialDelay)
        assertEquals(true, periodic.constraints.requiresCharging())
    }

    @Test
    fun `an observer refresh only adds chapters while charging`() = runBlocking {
        var refreshes = 0

        refreshAutomaticPreparationQueueIfCharging(charging = false) { refreshes++ }
        assertEquals(0, refreshes)

        refreshAutomaticPreparationQueueIfCharging(charging = true) { refreshes++ }
        assertEquals(1, refreshes)
    }

    @Test
    fun `nothing runs when the switch is off`() = runBlocking {
        var started = false

        val ran = runAutomaticPreparationIfEnabled(enabled = false) { started = true }

        assertFalse(ran)
        assertFalse(started)
    }
}
