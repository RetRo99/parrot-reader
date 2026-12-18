package com.retro99.base.book

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CloudBookIdentityTest {
    @Test
    fun `a Dropbox book goes by the placeholder title with no author`() {
        assertEquals("Dropbox book", CloudBookIdentity.title("Emma", dropbox = true))
        assertNull(CloudBookIdentity.detail("Jane Austen", dropbox = true))
    }

    @Test
    fun `any other book keeps its real title and author`() {
        assertEquals("Emma", CloudBookIdentity.title("Emma", dropbox = false))
        assertEquals("Jane Austen", CloudBookIdentity.detail("Jane Austen", dropbox = false))
    }
}
