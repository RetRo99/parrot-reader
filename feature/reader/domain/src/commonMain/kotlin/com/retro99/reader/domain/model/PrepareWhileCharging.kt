package com.retro99.reader.domain.model

/** Legacy state of the notice shown when charging preparation used to turn itself on. */
enum class PrepareAutoOnNotice { NONE, PENDING, SHOWN }

/** The person flipped "Prepare upcoming chapters while charging" by hand: from now on only their value counts. */
fun ReaderSettingsDomainModel.choosingPrepareUpcomingWhileCharging(enabled: Boolean): ReaderSettingsDomainModel =
    copy(
        prepareUpcomingWhileCharging = enabled,
        prepareUpcomingWhileChargingChosen = true,
        prepareAutoOnNotice = if (prepareAutoOnNotice == PrepareAutoOnNotice.PENDING) PrepareAutoOnNotice.SHOWN else prepareAutoOnNotice,
    )

/** Records listening history without opting this phone into chapter preparation. */
fun ReaderSettingsDomainModel.afterDeviceVoiceListenedHere(): ReaderSettingsDomainModel =
    copy(deviceVoiceListenedHere = true, hasListenedWithDeviceVoice = true)
