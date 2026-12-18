@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.onboarding.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.setActive
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.create
import platform.darwin.NSObject

@Composable
actual fun rememberListenPlayer(): ListenPlayer {
    val player = remember { IosListenPlayer() }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

/** AVAudioPlayer over the clip's bytes. Written for iPhone parity and NOT built or run in run onboarding-listen. */
internal class IosListenPlayer : ListenPlayer {
    private var player: AVAudioPlayer? = null
    private var delegate: AVAudioPlayerDelegateProtocol? = null // the player holds it weakly
    private var rate = 1f
    private var ended = false
    private var failed = false

    override fun load(uri: String, bytes: ByteArray) {
        require(bytes.isNotEmpty()) { "empty clip" } // addressOf(0) throws on an empty array
        release()
        failed = false
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeSpokenAudio, options = 0u, error = null)
        session.setActive(true, error = null)
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        // initWithData:error: gives nil for a corrupt clip: a throw here is handled by the screen as a failed clip, never a crash.
        val next: AVAudioPlayer = runCatching { AVAudioPlayer(data = data, error = null) }.getOrNull() ?: error("clip does not decode")
        val d = object : NSObject(), AVAudioPlayerDelegateProtocol {
            override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) { ended = true }
            override fun audioPlayerDecodeErrorDidOccur(player: AVAudioPlayer, error: NSError?) { failed = true }
        }
        next.delegate = d
        next.enableRate = true
        next.prepareToPlay()
        player = next; delegate = d
    }

    override fun play() {
        val p = player ?: return
        if (ended) { p.currentTime = 0.0; ended = false }
        p.rate = rate
        p.play()
    }

    override fun pause() { player?.pause() }
    override fun seekTo(seconds: Double) { ended = false; player?.currentTime = seconds }
    override fun setRate(rate: Float) { this.rate = rate; player?.rate = rate }
    override val positionSec get() = if (ended) durationSec else player?.currentTime ?: 0.0
    override val durationSec get() = player?.duration ?: 0.0
    override val isPlaying get() = !ended && player?.playing == true
    override val isEnded get() = ended
    override val hasFailed get() = failed

    override fun release() {
        player?.stop(); player = null; delegate = null
    }
}
