package com.retro99.reader.ui.reader

internal fun dispatchStopListening(
    source: ListenSource,
    stopNarration: () -> Unit,
    stopDeviceVoice: () -> Unit,
) {
    when (source) {
        ListenSource.NARRATION -> stopNarration()
        ListenSource.DEVICE_VOICE -> stopDeviceVoice()
    }
}
