package com.retro99.reader.ui.reader

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class VisibleReadersTest {
    @Test fun `a book is open from the first reader until the last one closes`() = runTest {
        VisibleReaders.opened("a"); VisibleReaders.opened("a"); VisibleReaders.opened("b")
        assertEquals(setOf("a", "b"), VisibleReaders.books.first())
        VisibleReaders.closed("a")
        assertEquals(setOf("a", "b"), VisibleReaders.books.first())
        VisibleReaders.closed("a"); VisibleReaders.closed("b")
        assertEquals(emptySet(), VisibleReaders.books.first())
    }
}
