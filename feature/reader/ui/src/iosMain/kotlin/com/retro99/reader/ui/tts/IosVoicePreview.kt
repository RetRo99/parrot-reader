@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.reader.ui.navigator.TtsPreviewState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.FileSystem
import okio.Path
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.setActive
import platform.Foundation.NSURL
import platform.darwin.NSObject

/** Plays one finished preview file. R5b swaps the [AvAudioPlayerPreviewOutput] default for R3's player. */
interface TtsPreviewAudioOutput {
    /** Starts [file] at [speed], pitch kept; [onEnd] runs once when it ends or fails. False when it could not start. */
    fun play(file: Path, speed: Float = 1f, onEnd: () -> Unit): Boolean

    fun stop()
}

/** "Try this voice" on iPhone: synthesizes the sample into one file and plays it. */
class IosVoicePreview(
    private val synthesizer: TtsSynthesizer,
    private val output: TtsPreviewAudioOutput = AvAudioPlayerPreviewOutput(),
    private val file: Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "parrot-voice-preview.wav",
) {
    private val mutableState = MutableStateFlow(TtsPreviewState.IDLE)
    val state: StateFlow<TtsPreviewState> = mutableState.asStateFlow()

    suspend fun play(text: String, voiceId: String?, rate: Float, pitch: Float): Boolean {
        stop()
        if (text.isBlank()) return false
        mutableState.value = TtsPreviewState.LOADING
        // As reading does: Supertonic above its cap is made at the cap and sped up by the player (RA-56).
        val result = synthesizer.synthesize(text, voiceId, TtsSpeechRate.synthesisRate(voiceId, rate), pitch, file, language = null)
        val started = result.status == TtsSynthesisStatus.SUCCESS &&
            output.play(file, TtsSpeechRate.playerSpeed(voiceId, rate)) { mutableState.value = TtsPreviewState.IDLE }
        mutableState.value = if (started) TtsPreviewState.SPEAKING else TtsPreviewState.IDLE
        return started
    }

    fun stop() {
        output.stop()
        mutableState.value = TtsPreviewState.IDLE
    }
}

/** shortcut: a short-lived AVAudioPlayer until R3's player exists; R5b swaps it in. */
class AvAudioPlayerPreviewOutput : TtsPreviewAudioOutput {
    private var player: AVAudioPlayer? = null
    private var delegate: AVAudioPlayerDelegateProtocol? = null // the player holds it weakly

    override fun play(file: Path, speed: Float, onEnd: () -> Unit): Boolean {
        stop()
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeSpokenAudio, options = 0u, error = null)
        session.setActive(true, error = null)
        val next = AVAudioPlayer(contentsOfURL = NSURL.fileURLWithPath(file.toString()), error = null)
        val finished = object : NSObject(), AVAudioPlayerDelegateProtocol {
            override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) = onEnd()
        }
        next.delegate = finished
        debugReadAloudVolume()?.let { next.volume = it }
        next.enableRate = speed != 1f
        next.rate = speed
        if (!next.play()) return false
        player = next
        delegate = finished
        return true
    }

    override fun stop() {
        player?.stop()
        player = null
        delegate = null
    }
}
