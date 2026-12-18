package com.retro99.base.ui.sharing

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnSaveFailureTest {
    @Test
    fun `a cancelled save is rethrown and not reported`() {
        var reported = false
        val cancelled = runCatching<Unit> { throw CancellationException("cancelled") }
        val thrown = runCatching { cancelled.onSaveFailure { reported = true } }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertEquals(false, reported)
    }

    @Test
    fun `any other save failure is reported`() {
        var reported: Throwable? = null
        runCatching<Unit> { throw java.io.IOException("disk full") }.onSaveFailure { reported = it }
        assertEquals("disk full", reported?.message)
    }

    private fun source() = java.io.File.createTempFile("save", ".txt").apply { writeText("notes"); deleteOnExit() }

    @Test
    fun `a file save copies the bytes and a failed one is reported and returns false`() {
        val out = java.io.ByteArrayOutputStream()
        assertTrue(copyFileTo({ out }, source()) { throw AssertionError("reported") })
        assertEquals("notes", out.toString())
        var reported: Throwable? = null
        assertEquals(false, copyFileTo({ null }, source()) { reported = it })
        assertTrue(reported != null)
    }

    @Test
    fun `a cancelled file save is rethrown from the call site and not reported`() {
        var reported = false
        val thrown = runCatching { copyFileTo({ throw CancellationException("cancelled") }, source()) { reported = true } }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertEquals(false, reported)
    }
}
