package com.retro99.parrot.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IncomingUriTest {
    private val own = "com.lunariastudios.retro99.parrot"

    @Test
    fun `a content uri from another app is accepted`() {
        assertTrue(acceptIncomingUri("content", "com.android.providers.media.documents", own))
        assertTrue(acceptIncomingUri("content", "com.lunariastudios.retro99.parrot2.files", own))
    }

    @Test
    fun `a file uri is never accepted so another app cannot name Parrot's own private files`() {
        assertFalse(acceptIncomingUri("file", "", own))
        assertFalse(acceptIncomingUri("FILE", null, own))
        assertFalse(acceptIncomingUri(null, null, own))
        assertFalse(acceptIncomingUri("http", "example.com", own))
    }

    @Test
    fun `a content uri of Parrot's own provider is refused`() {
        assertFalse(acceptIncomingUri("content", "$own.fileprovider", own))
        assertFalse(acceptIncomingUri("content", own, own))
        assertFalse(acceptIncomingUri("content", null, own))
    }

    @Test
    fun `one book added is opened and several are summarised`() {
        assertEquals(IncomingNext.Open("b1", "audiobook"), incomingNextStep(listOf("b1" to "audiobook")))
        assertEquals(IncomingNext.Added(2), incomingNextStep(listOf("b1" to "audiobook", "b2" to "audiobook")))
        assertEquals(IncomingNext.Nothing, incomingNextStep(emptyList()))
    }

    @Test
    fun `a user id before the authority cannot hide Parrot's own provider`() {
        assertFalse(acceptIncomingUri("content", "0@$own.fileprovider", own))
        assertFalse(acceptIncomingUri("content", "10@$own", own))
        assertFalse(acceptIncomingUri("content", "0@com.android.providers.media.documents", own))
    }

    @Test
    fun `a port a trailing dot or capitals cannot hide Parrot's own provider`() {
        assertFalse(acceptIncomingUri("content", "$own.fileprovider:80", own))
        assertFalse(acceptIncomingUri("content", "$own.fileprovider.", own))
        assertFalse(acceptIncomingUri("content", "$own.FileProvider".uppercase(), own))
        assertFalse(acceptIncomingUri("content", "$own:1", own))
        assertTrue(acceptIncomingUri("content", "com.android.providers.media.documents:1", own))
    }
}
