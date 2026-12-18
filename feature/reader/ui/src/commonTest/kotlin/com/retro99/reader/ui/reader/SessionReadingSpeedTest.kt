package com.retro99.reader.ui.reader

import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SessionReadingSpeedTest {
    @Test
    fun `a comic session has no speed even with a settings speed`() {
        assertNull(sessionReadingSpeed(comic = true, measuredWpm = 300, settingsWpm = 180))
    }

    @Test
    fun `a book session takes the measured then the settings then the one default speed`() {
        assertEquals(300, sessionReadingSpeed(comic = false, measuredWpm = 300, settingsWpm = 180))
        assertEquals(180, sessionReadingSpeed(comic = false, measuredWpm = null, settingsWpm = 180))
        assertEquals(ReaderSettingsDomainModel.DEFAULT_READING_SPEED_WPM, sessionReadingSpeed(comic = false, measuredWpm = null, settingsWpm = null))
    }
}
