package com.retro99.reader.ui.reader

import com.retro99.reader.ui.bridge.readerPrefersHyphensOnPhone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderIosPresentationTest {
    @Test
    fun `web links stay in the reader browser sheet`() {
        assertEquals(ReaderExternalLinkPresentation.IN_APP_BROWSER, readerExternalLinkPresentation("https"))
        assertEquals(ReaderExternalLinkPresentation.IN_APP_BROWSER, readerExternalLinkPresentation("HTTP"))
    }

    @Test
    fun `external schemes require confirmation and missing schemes are ignored`() {
        assertEquals(ReaderExternalLinkPresentation.CONFIRM_OUTSIDE_APP, readerExternalLinkPresentation("mailto"))
        assertEquals(ReaderExternalLinkPresentation.CONFIRM_OUTSIDE_APP, readerExternalLinkPresentation("tel"))
        assertEquals(ReaderExternalLinkPresentation.IGNORE, readerExternalLinkPresentation(null))
    }

    @Test
    fun `unrecognized schemes cannot request an outside app`() {
        assertEquals(ReaderExternalLinkPresentation.IGNORE, readerExternalLinkPresentation("file"))
        assertEquals(ReaderExternalLinkPresentation.IGNORE, readerExternalLinkPresentation("someapp"))
    }

    @Test
    fun `justified iPhone pages request automatic hyphenation`() {
        assertTrue(readerPrefersHyphensOnPhone("JUSTIFY", phone = true))
        assertTrue(readerPrefersHyphensOnPhone("START", phone = true, publisherStyles = true))
        assertFalse(readerPrefersHyphensOnPhone("START", phone = true))
        assertFalse(readerPrefersHyphensOnPhone("JUSTIFY", phone = false))
    }
}
