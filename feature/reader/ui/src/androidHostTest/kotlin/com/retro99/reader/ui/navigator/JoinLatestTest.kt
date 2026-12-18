package com.retro99.reader.ui.navigator

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Play waits for the chapter preparation that is current when it ends, not the one it first saw. */
class JoinLatestTest {

    @Test
    fun `a preparation replaced while waiting is followed to the newer one`() = runBlocking {
        val first = Job()
        var current: Job? = first
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) { joinLatest { current } }
        val second = Job()
        current = second
        first.cancel()
        yield()
        assertFalse(waiter.isCompleted)
        second.complete()
        waiter.join()
        assertTrue(waiter.isCompleted)
    }

    @Test
    fun `no preparation returns at once`() = runBlocking {
        joinLatest { null }
    }
}
