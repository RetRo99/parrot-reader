package com.retro99.parrot.android

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class IncomingBookTest {
    @Test
    fun `the file shows as importing until its import ends`() = runBlocking {
        IncomingBook.whileImporting("Big.epub") {
            assertEquals(listOf("Big.epub"), IncomingBook.importing.value)
        }
        assertEquals(emptyList(), IncomingBook.importing.value)
    }

    @Test
    fun `a failed import stops showing as importing`() = runBlocking {
        runCatching { IncomingBook.whileImporting("Broken.epub") { error("unreadable") } }
        assertEquals(emptyList(), IncomingBook.importing.value)
    }
}
