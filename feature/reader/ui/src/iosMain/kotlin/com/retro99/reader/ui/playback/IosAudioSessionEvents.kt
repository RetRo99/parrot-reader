package com.retro99.reader.ui.playback

import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.darwin.NSObjectProtocol

/**
 * The audio session events every iPhone player must answer, on the main queue: a call or
 * another app's audio ([onPause] with resumeLater = true, then [onResume] if iOS says so),
 * headphones or Bluetooth gone ([onPause], resumeLater = false), and the media services
 * restarting ([onMediaServicesReset]: every AVAudioEngine and AVPlayer must be rebuilt).
 * Used by read aloud's [com.retro99.reader.ui.tts.AvTtsEnginePlayer], the audiobook player
 * and MediaOverlayPlayer.swift.
 */
class IosAudioSessionEvents(
    private val onPause: (resumeLater: Boolean) -> Unit,
    private val onResume: () -> Unit,
    private val onMediaServicesReset: () -> Unit,
    private val center: NSNotificationCenter = NSNotificationCenter.defaultCenter,
) {
    /** Swift has no default arguments for Kotlin: this is the shared session's center. */
    constructor(onPause: (Boolean) -> Unit, onResume: () -> Unit) :
        this(onPause, onResume, {}, NSNotificationCenter.defaultCenter)

    private val observers: List<NSObjectProtocol> = listOf(
        observe(AVAudioSessionInterruptionNotification) { info ->
            when (info.number(AVAudioSessionInterruptionTypeKey)) {
                AVAudioSessionInterruptionTypeBegan -> onPause(true)
                AVAudioSessionInterruptionTypeEnded -> {
                    val options = info.number(AVAudioSessionInterruptionOptionKey) ?: 0uL
                    if (options and AVAudioSessionInterruptionOptionShouldResume != 0uL) onResume()
                }
            }
        },
        observe(AVAudioSessionRouteChangeNotification) { info ->
            if (info.number(AVAudioSessionRouteChangeReasonKey) == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                onPause(false)
            }
        },
        observe(AVAudioSessionMediaServicesWereResetNotification) { onMediaServicesReset() },
    )

    fun release() = observers.forEach(center::removeObserver)

    private fun observe(name: String?, handle: (Map<Any?, *>) -> Unit): NSObjectProtocol =
        center.addObserverForName(name, `object` = null, queue = NSOperationQueue.mainQueue) { note: NSNotification? ->
            handle(note?.userInfo.orEmpty())
        }

    private fun Map<Any?, *>.number(key: String?): ULong? = (this[key] as? NSNumber)?.unsignedLongValue
}
