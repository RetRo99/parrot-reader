package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.CastStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Cast mode and the Slovenian natural voice are hidden for 1.0 behind one flag each; the flag on gives today's screens back. */
class HiddenForOneZeroTest {

    @Test
    fun `the cast row is not offered while Cast mode is off`() {
        assertNull(castRow(CastStatus.Off, isWeb = false))
        assertNull(castRow(CastStatus.Off, isWeb = false, castMode = false))
    }

    @Test
    fun `the cast row comes back with the flag on and stays off on the web`() {
        assertNotNull(castRow(CastStatus.Off, isWeb = false, castMode = true))
        assertNull(castRow(CastStatus.Off, isWeb = true, castMode = true))
    }

    @Test
    fun `a Slovenian book gets the English only note while the voice is hidden`() {
        assertEquals(NaturalVoicesNote.EnglishOnly, naturalVoicesNote("sl"))
        assertEquals(NaturalVoicesNote.BookLanguage, naturalVoicesNote("sl", slovenian = true))
        assertEquals(NaturalVoicesNote.BookLanguage, naturalVoicesNote("hr"))
    }
}
