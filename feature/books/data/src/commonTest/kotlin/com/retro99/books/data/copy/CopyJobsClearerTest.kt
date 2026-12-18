package com.retro99.books.data.copy

import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** One provider that throws on sign-out skips none of the others. */
class CopyJobsClearerTest {
    @Test
    fun `every provider is cleared before the first failure is reported`() = runTest {
        val cleared = mutableListOf<String>()

        val failure = assertFailsWith<IllegalStateException> {
            clearEach(
                { cleared += "storyteller" },
                { cleared += "audiobookshelf"; error("first") },
                { cleared += "parrot-cloud"; error("second") },
            )
        }

        assertEquals(listOf("storyteller", "audiobookshelf", "parrot-cloud"), cleared)
        assertEquals("first", failure.message)
    }

    @Test
    fun `nothing is thrown when every provider clears`() = runTest {
        val cleared = mutableListOf<String>()
        clearEach({ cleared += "a" }, { cleared += "b" })
        assertEquals(listOf("a", "b"), cleared)
    }

    @Test
    fun `a cancelled sign-out stops at once`() = runTest {
        val cleared = mutableListOf<String>()
        assertFailsWith<CancellationException> {
            clearEach({ throw CancellationException("gone") }, { cleared += "after" })
        }
        assertEquals(emptyList(), cleared)
    }
}
