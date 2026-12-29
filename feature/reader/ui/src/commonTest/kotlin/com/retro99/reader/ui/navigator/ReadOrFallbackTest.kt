package com.retro99.reader.ui.navigator

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.LoggerConfig
import co.touchlab.kermit.Severity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadOrFallbackTest {
    private val errors = mutableListOf<String>()
    private val log = Logger(
        object : LoggerConfig {
            override val logWriterList = listOf(
                object : LogWriter() {
                    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                        if (severity >= Severity.Error) errors += message
                    }
                },
            )
            override val minSeverity = Severity.Verbose
        },
        "test",
    )

    @Test
    fun aCancelledReadLogsNoErrorAndPropagatesCancellation() = runTest {
        val error = runCatching {
            readOrFallback("fallback", "read failed", log) { throw CancellationException("job cancelled") }
        }.exceptionOrNull()

        assertTrue(error is CancellationException, "got $error")
        assertTrue(errors.isEmpty(), "got $errors")
    }

    @Test
    fun aRealFailureLogsAtErrorAndAnswersTheFallback() = runTest {
        val result = readOrFallback("fallback", "read failed", log) { error("boom") }

        assertEquals("fallback", result)
        assertEquals(listOf("read failed"), errors)
    }
}
