package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreparedLookupReuseTest {

    @Test
    fun `the same chapter and account state reuses a young lookup`() {
        assertTrue(mayReusePreparedLookup(true, 5_000, 120_000, "p1|linked", "p1|linked"))
    }

    @Test
    fun `a lookup begun before the profile was linked is not reused after the link`() {
        assertFalse(mayReusePreparedLookup(true, 5_000, 120_000, "p1|unlinked", "p1|linked"))
    }

    @Test
    fun `a lookup begun under another profile is not reused`() {
        assertFalse(mayReusePreparedLookup(true, 5_000, 120_000, "p1|linked", "p2|linked"))
    }

    @Test
    fun `another chapter or an old lookup is not reused`() {
        assertFalse(mayReusePreparedLookup(false, 5_000, 120_000, "p1|linked", "p1|linked"))
        assertFalse(mayReusePreparedLookup(true, 120_000, 120_000, "p1|linked", "p1|linked"))
    }
}
