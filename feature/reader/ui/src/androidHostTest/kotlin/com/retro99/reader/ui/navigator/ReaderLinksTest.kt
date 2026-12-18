package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0173 (external links did nothing) and QA-BUG-0172 (a link back to another file landed a screen late). */
class ReaderLinksTest {
    @Test
    fun `web and mail links are handed to the system`() {
        assertEquals("https://example.com/", externalLinkTarget("https://example.com/"))
        assertEquals("http://example.com/a?b=1", externalLinkTarget("http://example.com/a?b=1"))
        assertEquals("mailto:author@example.com", externalLinkTarget("mailto:author@example.com"))
    }

    @Test
    fun `anything else is not opened`() {
        assertNull(externalLinkTarget("javascript:alert(1)"))
        assertNull(externalLinkTarget("file:///sdcard/secret.txt"))
        assertNull(externalLinkTarget("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(externalLinkTarget("not a url"))
    }

    @Test
    fun `a link inside the open file is left to Readium`() {
        assertTrue(readiumFollowsLink("OEBPS/c1.xhtml", "OEBPS/c1.xhtml"))
    }

    @Test
    fun `a link to another file is followed by Parrot`() {
        assertFalse(readiumFollowsLink("OEBPS/notes.xhtml", "OEBPS/c1.xhtml"))
        assertFalse(readiumFollowsLink(null, "OEBPS/c1.xhtml"))
    }

    @Test
    fun `a link with characters that need encoding still opens`() {
        assertEquals("https://example.com/a%20b?q=%C3%BC", externalLinkTarget("https://example.com/a b?q=ü"))
        assertEquals("https://example.com/caf%C3%A9", externalLinkTarget("https://example.com/café"))
    }

    @Test
    fun `an encoded link is not encoded twice`() {
        assertEquals("https://example.com/a%20b?x=%7B1%7D", externalLinkTarget("https://example.com/a%20b?x=%7B1%7D"))
        assertEquals("https://example.com/a?b=1&c=2#top", externalLinkTarget("https://example.com/a?b=1&c=2#top"))
    }

    @Test
    fun `phone links are handed to the system`() {
        assertEquals("tel:+38612345678", externalLinkTarget("tel:+38612345678"))
    }
}
