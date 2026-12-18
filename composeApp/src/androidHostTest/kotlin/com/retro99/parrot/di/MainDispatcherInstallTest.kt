package com.retro99.parrot.di

import kotlinx.coroutines.Dispatchers
import kotlin.concurrent.thread
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * Leftover coroutines of an earlier test's graph still use Dispatchers.Main while the next graph
 * sets it, and the test dispatcher then fails with "Dispatchers.Main is used concurrently with
 * setting it" (QA-BUG-0418). Graphs must not set or reset Main again and again.
 */
class MainDispatcherInstallTest {
    @Test
    fun `graphs opened while another thread uses Main never fail to set it`() {
        installMain()
        var failure: Throwable? = null
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val user = thread {
            while (!stop.get()) Dispatchers.Main.isDispatchNeeded(EmptyCoroutineContext)
        }
        try {
            repeat(20_000) { installMain() }
        } catch (e: Throwable) {
            failure = e
        } finally {
            stop.set(true)
            user.join()
        }
        assertNull(failure?.toString())
    }
}
