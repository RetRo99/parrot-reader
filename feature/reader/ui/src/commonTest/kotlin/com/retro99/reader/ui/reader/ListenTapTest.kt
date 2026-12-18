package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ListenTapTest {
    @Test
    fun `RA-49 the first Listen tap opens the sheet and not only the card`() {
        assertEquals(ListenTap.START_IN_SHEET, listenTap(cardShowing = false, isReadingOn = false, canStartListening = true))
    }

    @Test
    fun `RA-49 the first tap on a card the reader reopened with opens the sheet and does not stop`() {
        assertEquals(ListenTap.OPEN_SHEET, listenTap(cardShowing = true, isReadingOn = false, canStartListening = true, sheetSeenWithCard = false))
    }

    @Test
    fun `a tap with the card showing opens the sheet while reading and dismisses the idle card`() {
        assertEquals(ListenTap.OPEN_SHEET, listenTap(cardShowing = true, isReadingOn = true, canStartListening = true))
        assertEquals(ListenTap.DISMISS_CARD, listenTap(cardShowing = true, isReadingOn = false, canStartListening = true))
        assertEquals(ListenTap.OPEN_SHEET, listenTap(cardShowing = false, isReadingOn = false, canStartListening = false))
    }

    @Test
    fun `a dock Play before the device voice is set up also asks to read`() {
        assertTrue(dockPlayAlsoAsksToRead(cardShowing = false, canStartListening = false, deviceVoice = true))
    }

    @Test
    fun `a dock Play that can start or has a card or recorded narration asks nothing extra`() {
        assertFalse(dockPlayAlsoAsksToRead(cardShowing = false, canStartListening = true, deviceVoice = true))
        assertFalse(dockPlayAlsoAsksToRead(cardShowing = true, canStartListening = false, deviceVoice = true))
        assertFalse(dockPlayAlsoAsksToRead(cardShowing = false, canStartListening = false, deviceVoice = false))
    }
}
