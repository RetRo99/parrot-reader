package com.retro99.cloudaccount.domain

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class InterruptedGoogleSignInNoticeTest {
    private val notice = InterruptedGoogleSignInNotice

    @AfterTest
    fun reset() = notice.consume()

    private suspend fun waiting(): Boolean = withTimeoutOrNull(1) { notice.failures.first() } != null

    @Test
    fun `a failed exchange is surfaced`() = runTest {
        notice.exchange("code", { error("expired") })
        assertEquals(true, waiting())
    }

    @Test
    fun `a failed exchange is shown once`() = runTest {
        notice.exchange("code", { error("expired") })
        notice.consume()
        assertEquals(false, waiting())
    }

    @Test
    fun `a successful exchange surfaces nothing`() = runTest {
        notice.exchange("code", { })
        assertEquals(false, waiting())
    }

    @Test
    fun `no orphan code surfaces nothing and does not exchange`() = runTest {
        var called = false
        notice.exchange(null, { called = true })
        assertEquals(false, called)
        assertEquals(false, waiting())
    }

    @Test
    fun `a later success clears an unshown failure`() = runTest {
        notice.exchange("a", { error("expired") })
        notice.exchange("b", { })
        assertEquals(false, waiting())
    }
}
