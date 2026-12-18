package com.retro99.reader.ui.tts

import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.model.afterDeviceVoiceListenedHere
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Marks this phone as having listened with a device voice: at once for earlier listeners (any
 * device-voice history row, or [earlierEvidence]), otherwise when the first finished sentence's
 * history row appears. Returns without saving when the phone is already marked.
 */
internal suspend fun recordDeviceVoiceListenedHere(
    settings: Flow<ReaderSettingsDomainModel>,
    save: suspend (ReaderSettingsDomainModel) -> Unit,
    historyRows: Flow<List<*>>,
    earlierEvidence: () -> Boolean,
) {
    if (settings.first().deviceVoiceListenedHere) return
    if (!earlierEvidence()) historyRows.first { rows -> rows.isNotEmpty() }
    val current = settings.first()
    if (!current.deviceVoiceListenedHere) save(current.afterDeviceVoiceListenedHere())
}

/** Phase A "save audio while listening": a complete automatic chapter not made while charging nor from the cloud. */
internal fun TtsPreparedStore.hasChapterSavedWhileListening(): Boolean =
    completeChapters().any { chapter ->
        isPreparedAutomatically(chapter.id) && !isPreparedWhileCharging(chapter.id) && !isFromAnotherDevice(chapter.id)
    }
