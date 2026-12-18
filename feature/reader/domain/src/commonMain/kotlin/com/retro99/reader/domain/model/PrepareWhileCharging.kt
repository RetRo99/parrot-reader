package com.retro99.reader.domain.model

/** The one-time line telling the person the charging switch turned itself on. */
enum class PrepareAutoOnNotice { NONE, PENDING, SHOWN }

/** The person flipped "Prepare upcoming chapters while charging" by hand: from now on only their value counts. */
fun ReaderSettingsDomainModel.choosingPrepareUpcomingWhileCharging(enabled: Boolean): ReaderSettingsDomainModel =
    copy(
        prepareUpcomingWhileCharging = enabled,
        prepareUpcomingWhileChargingChosen = true,
        prepareAutoOnNotice = if (prepareAutoOnNotice == PrepareAutoOnNotice.PENDING) PrepareAutoOnNotice.SHOWN else prepareAutoOnNotice,
    )

/**
 * This phone has listened with a device voice. If the switch was not chosen and was off, it turns
 * itself on now and the one-time notice becomes pending.
 */
fun ReaderSettingsDomainModel.afterDeviceVoiceListenedHere(): ReaderSettingsDomainModel {
    val turnsItselfOn = !prepareUpcomingWhileChargingChosen && !prepareUpcomingWhileCharging
    return copy(
        prepareUpcomingWhileCharging = prepareUpcomingWhileCharging || turnsItselfOn,
        deviceVoiceListenedHere = true,
        hasListenedWithDeviceVoice = true,
        prepareAutoOnNotice = if (turnsItselfOn && prepareAutoOnNotice == PrepareAutoOnNotice.NONE) {
            PrepareAutoOnNotice.PENDING
        } else {
            prepareAutoOnNotice
        },
    )
}

/** The Listening sheet's voice card carries the one-time line until OK, Settings or a manual flip. */
val ReaderSettingsDomainModel.showsPrepareAutoOnNotice: Boolean
    get() = prepareAutoOnNotice == PrepareAutoOnNotice.PENDING

/**
 * Asks the next reader Settings screen to open on its Read aloud tab (the one-time line's
 * Settings button); process-wide like the Settings screen's own last-tab memory.
 */
object ReadAloudSettingsRequest {
    @kotlin.concurrent.Volatile
    var pending: Boolean = false
}

/** OK or Settings on the one-time line: never shown again. */
fun ReaderSettingsDomainModel.dismissingPrepareAutoOnNotice(): ReaderSettingsDomainModel =
    copy(prepareAutoOnNotice = PrepareAutoOnNotice.SHOWN)
