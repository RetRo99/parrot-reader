package com.retro99.reader.data.model

import com.retro99.database.api.reader.ReaderSettingsEntity
import com.retro99.reader.domain.model.PrepareAutoOnNotice
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.choosingPrepareUpcomingWhileCharging
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The switch's value is `chosen ? stored : listened here`; a stored phase C "on" stays on. */
class PrepareWhileChargingDefaultTest {

    private fun effective(vararg stored: Pair<String, String>): ReaderSettingsDomainModel =
        ReaderSettingsJsonCodec.decode(
            stored.map { (key, value) -> ReaderSettingsEntity(key, value, remoteRevision = null, deletedAt = null) },
        ).toDomain()

    @Test
    fun `never listened here is off`() {
        assertFalse(effective().prepareUpcomingWhileCharging)
        assertFalse(effective("prepare_upcoming_while_charging" to "false").prepareUpcomingWhileCharging)
    }

    @Test
    fun `listened here is on`() {
        assertTrue(effective("device_voice_listened_here" to "true").prepareUpcomingWhileCharging)
    }

    @Test
    fun `listened on another phone only is still off here`() {
        assertFalse(effective("has_listened_with_device_voice" to "true").prepareUpcomingWhileCharging)
    }

    @Test
    fun `chosen off stays off after listening`() {
        val settings = effective(
            "prepare_upcoming_while_charging" to "false",
            "prepare_upcoming_while_charging_chosen" to "true",
            "device_voice_listened_here" to "true",
        )
        assertFalse(settings.prepareUpcomingWhileCharging)
    }

    @Test
    fun `stored off from phase C with listening evidence is on`() {
        val settings = effective(
            "prepare_upcoming_while_charging" to "false",
            "device_voice_listened_here" to "true",
        )
        assertTrue(settings.prepareUpcomingWhileCharging)
    }

    @Test
    fun `stored on from phase C stays on`() {
        assertTrue(effective("prepare_upcoming_while_charging" to "true").prepareUpcomingWhileCharging)
    }

    @Test
    fun `the toggle sets chosen and its value survives listening`() {
        val listened = effective("device_voice_listened_here" to "true")
        assertTrue(listened.prepareUpcomingWhileCharging)

        val turnedOff = listened.choosingPrepareUpcomingWhileCharging(false)
        assertTrue(turnedOff.prepareUpcomingWhileChargingChosen)
        assertFalse(turnedOff.prepareUpcomingWhileCharging)
        assertFalse(turnedOff.toLocal().toDomain().prepareUpcomingWhileCharging)

        val turnedOn = ReaderSettingsDomainModel().choosingPrepareUpcomingWhileCharging(true)
        assertTrue(turnedOn.prepareUpcomingWhileChargingChosen)
        assertTrue(turnedOn.toLocal().toDomain().prepareUpcomingWhileCharging)
    }

    @Test
    fun `new keys round trip through the local model`() {
        val domain = ReaderSettingsDomainModel(
            prepareUpcomingWhileChargingChosen = true,
            deviceVoiceListenedHere = true,
            hasListenedWithDeviceVoice = true,
            prepareAutoOnNotice = PrepareAutoOnNotice.PENDING,
        )
        assertEquals(domain, domain.toLocal().toDomain())
        assertEquals(PrepareAutoOnNotice.SHOWN, ReaderSettingsLocalModel(prepareAutoOnNotice = "shown").toDomain().prepareAutoOnNotice)
        assertEquals(PrepareAutoOnNotice.NONE, ReaderSettingsLocalModel(prepareAutoOnNotice = "junk").toDomain().prepareAutoOnNotice)
    }

    @Test
    fun `a stale save never takes back one-way local flags`() {
        val stored = ReaderSettingsLocalModel(
            prepareUpcomingWhileCharging = false,
            prepareUpcomingWhileChargingChosen = true,
            deviceVoiceListenedHere = true,
            hasListenedWithDeviceVoice = true,
            prepareAutoOnNotice = "shown",
        )
        val stale = ReaderSettingsLocalModel(fontSize = 2.0, prepareUpcomingWhileCharging = true, prepareAutoOnNotice = "pending")

        assertEquals(stored.copy(fontSize = 2.0), stale.keepingOneWayFlags(stored))
        // A fresh choice is kept as written.
        val chosenOn = stored.copy(prepareUpcomingWhileCharging = true)
        assertEquals(chosenOn, chosenOn.keepingOneWayFlags(stored))
    }

    @Test
    fun `without a choice a save never turns the switch off`() {
        // The reader's in-book settings save does not carry the switch and writes false.
        val selfOn = ReaderSettingsLocalModel(prepareUpcomingWhileCharging = true, deviceVoiceListenedHere = true)
        val readerSave = ReaderSettingsLocalModel(fontSize = 2.0)
        assertTrue(readerSave.keepingOneWayFlags(selfOn).prepareUpcomingWhileCharging)
        val phaseCOn = ReaderSettingsLocalModel(prepareUpcomingWhileCharging = true)
        assertTrue(readerSave.keepingOneWayFlags(phaseCOn).toDomain().prepareUpcomingWhileCharging)
    }

    @Test
    fun `the account flag is only written once true so a false never syncs over it`() {
        assertFalse(ReaderSettingsJsonCodec.encodeAll(ReaderSettingsLocalModel()).any { it.key == "has_listened_with_device_voice" })
        assertTrue(
            ReaderSettingsJsonCodec.encodeAll(ReaderSettingsLocalModel(hasListenedWithDeviceVoice = true))
                .any { it.key == "has_listened_with_device_voice" && it.value == "true" },
        )
    }
}
