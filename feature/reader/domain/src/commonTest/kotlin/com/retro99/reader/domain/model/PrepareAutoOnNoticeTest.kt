package com.retro99.reader.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrepareAutoOnNoticeTest {
    private val neverListened = ReaderSettingsDomainModel()

    @Test
    fun `pending when the switch turns itself on through listening`() {
        val listened = neverListened.afterDeviceVoiceListenedHere()
        assertTrue(listened.prepareUpcomingWhileCharging)
        assertEquals(PrepareAutoOnNotice.PENDING, listened.prepareAutoOnNotice)
    }

    @Test
    fun `not pending when it was already on`() {
        val phaseCOn = neverListened.copy(prepareUpcomingWhileCharging = true)
        assertEquals(PrepareAutoOnNotice.NONE, phaseCOn.afterDeviceVoiceListenedHere().prepareAutoOnNotice)
    }

    @Test
    fun `never on a manual turn-on - nor after listening once chosen`() {
        val turnedOn = neverListened.choosingPrepareUpcomingWhileCharging(true)
        assertEquals(PrepareAutoOnNotice.NONE, turnedOn.prepareAutoOnNotice)
        assertEquals(PrepareAutoOnNotice.NONE, turnedOn.afterDeviceVoiceListenedHere().prepareAutoOnNotice)
        val turnedOff = neverListened.choosingPrepareUpcomingWhileCharging(false)
        assertEquals(PrepareAutoOnNotice.NONE, turnedOff.afterDeviceVoiceListenedHere().prepareAutoOnNotice)
    }

    @Test
    fun `shown after OK or Settings`() {
        val pending = neverListened.afterDeviceVoiceListenedHere()
        assertEquals(PrepareAutoOnNotice.SHOWN, pending.dismissingPrepareAutoOnNotice().prepareAutoOnNotice)
    }

    @Test
    fun `shown after a manual flip either way`() {
        val pending = neverListened.afterDeviceVoiceListenedHere()
        assertEquals(PrepareAutoOnNotice.SHOWN, pending.choosingPrepareUpcomingWhileCharging(false).prepareAutoOnNotice)
        assertEquals(PrepareAutoOnNotice.SHOWN, pending.choosingPrepareUpcomingWhileCharging(true).prepareAutoOnNotice)
    }

    @Test
    fun `never twice`() {
        val shown = neverListened.afterDeviceVoiceListenedHere().dismissingPrepareAutoOnNotice()
        val again = shown.copy(deviceVoiceListenedHere = false).afterDeviceVoiceListenedHere()
        assertEquals(PrepareAutoOnNotice.SHOWN, again.prepareAutoOnNotice)
    }

    @Test
    fun `the voice card shows the line only while pending`() {
        assertEquals(false, neverListened.showsPrepareAutoOnNotice)
        assertEquals(true, neverListened.afterDeviceVoiceListenedHere().showsPrepareAutoOnNotice)
        assertEquals(false, neverListened.afterDeviceVoiceListenedHere().dismissingPrepareAutoOnNotice().showsPrepareAutoOnNotice)
    }
}
