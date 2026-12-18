package com.retro99.reader.data.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0187: a kept audiobook must hold every track its download record names. */
class ExpectedTrackCountTest {
    @Test
    fun `a multi-file record counts its tracks`() {
        assertEquals(3, expectedTrackCount("/api/items/a/file/1|/api/items/a/file/2|/api/items/a/file/3"))
    }

    @Test
    fun `a one-file record or none says nothing`() {
        assertNull(expectedTrackCount("/api/v2/books/a/files?format=audiobook"))
        assertNull(expectedTrackCount(null))
    }
}
