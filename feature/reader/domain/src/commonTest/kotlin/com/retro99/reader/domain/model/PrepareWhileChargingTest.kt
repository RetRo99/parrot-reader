package com.retro99.reader.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrepareWhileChargingTest {
    @Test
    fun `first listen only records listening history`() {
        val listened = ReaderSettingsDomainModel().afterDeviceVoiceListenedHere()
        assertTrue(listened.deviceVoiceListenedHere)
        assertTrue(listened.hasListenedWithDeviceVoice)
        assertFalse(listened.prepareUpcomingWhileCharging)
        assertFalse(listened.prepareUpcomingWhileChargingChosen)
        assertEquals(PrepareAutoOnNotice.NONE, listened.prepareAutoOnNotice)
    }

    @Test
    fun `listening preserves either explicit charging choice`() {
        for (choice in listOf(false, true)) {
            val settings = ReaderSettingsDomainModel().choosingPrepareUpcomingWhileCharging(choice)
            val listened = settings.afterDeviceVoiceListenedHere()
            assertTrue(listened.prepareUpcomingWhileChargingChosen)
            assertEquals(choice, listened.prepareUpcomingWhileCharging)
        }
    }
}
