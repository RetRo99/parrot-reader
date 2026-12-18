package com.retro99.reader.ui.navigator

import com.retro99.analytics.testing.RecordingAnalytics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0148: a throwing launch in read aloud's scope is reported, and the scope lives on. */
class ReadAloudExceptionHandlerTest {
    @Test
    fun `a launch that throws is reported and the next launch still runs`() = runTest {
        val analytics = RecordingAnalytics()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler) + readAloudExceptionHandler(analytics))
        var ran = false

        scope.launch { error("boom") }
        scope.launch { ran = true }

        assertEquals(listOf("boom"), analytics.exceptions.map { (error, _) -> error.message })
        assertEquals("read_aloud_background", analytics.exceptions.single().second.operation)
        assertEquals(true, ran)
    }
}
