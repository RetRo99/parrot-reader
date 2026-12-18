package com.retro99.dictionary

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** "Check for updates" says it could not check, whatever the engine throws. */
class DictionaryUpdateCheckTest {

    @Test
    fun aBrowserFetchErrorSaysItCouldNotCheck() = runTest {
        // Kotlin/Wasm surfaces a refused fetch as kotlin.Error, not an Exception.
        assertEquals(UPDATE_CHECK_FAILED, updateCheckFailure { throw Error("TypeError: Failed to fetch") })
    }

    @Test
    fun anExceptionSaysItCouldNotCheck() = runTest {
        assertEquals(UPDATE_CHECK_FAILED, updateCheckFailure { error("HTTP 404") })
    }

    @Test
    fun aCheckThatWorksSaysNothing() = runTest {
        assertNull(updateCheckFailure { })
    }

    @Test
    fun cancellationIsNotAFailure() = runTest {
        assertFailsWith<CancellationException> { updateCheckFailure { throw CancellationException("left") } }
    }
}
