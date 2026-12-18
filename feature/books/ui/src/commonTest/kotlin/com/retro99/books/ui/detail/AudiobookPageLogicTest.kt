package com.retro99.books.ui.detail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-2285: an audiobook page has one main action; the rest are in More, and a raw address is a Source row. */
class AudiobookPageLogicTest {
    @Test fun anEbookPageKeepsItsButtons() {
        assertFalse(audiobookMoreActions(primaryIsAudiobook = false, canQueue = true).any)
    }

    @Test fun anAudiobookPageMovesAllThreeIntoMore() {
        val more = audiobookMoreActions(primaryIsAudiobook = true, canQueue = true)
        assertTrue(more.markFinished && more.playNext && more.addToQueue)
    }

    @Test fun anAudiobookThatCannotBeQueuedKeepsMarkAsFinished() {
        val more = audiobookMoreActions(primaryIsAudiobook = true, canQueue = false)
        assertTrue(more.markFinished)
        assertFalse(more.playNext || more.addToQueue)
    }

    @Test fun aBareAddressBecomesTheSourceHost() {
        val split = splitDescriptionSource("A tale of two cities. https://archive.org/details/tale_librivox")
        assertEquals("A tale of two cities.", split.text)
        assertEquals("archive.org", split.host)
    }

    @Test fun anAddressInParenthesesLeavesNoEmptyBrackets() {
        val split = splitDescriptionSource("Read by Anna (https://www.librivox.org/some/page).")
        assertEquals("Read by Anna.", split.text)
        assertEquals("librivox.org", split.host)
    }

    @Test fun aDescriptionWithoutAddressIsUnchanged() {
        val split = splitDescriptionSource("Plain words only.")
        assertEquals("Plain words only.", split.text)
        assertNull(split.host)
    }

    @Test fun aDescriptionThatIsOnlyAnAddressHasNoTextLeft() {
        val split = splitDescriptionSource("https://archive.org/details/x")
        assertEquals("", split.text)
        assertEquals("archive.org", split.host)
    }
}
