package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.koin.compose.getKoin
import com.retro99.base.ownvoice.OwnVoiceAvailability
import com.retro99.base.ownvoice.OwnVoiceSampleCheck
import kotlinx.coroutines.flow.StateFlow

enum class OwnVoicePhase { Download, Unpack }

enum class OwnVoiceFailure { Network, NoSpace, Corrupt }

sealed interface OwnVoiceModelState {
    data object NotInstalled : OwnVoiceModelState
    data class Installing(val phase: OwnVoicePhase, val fraction: Float?) : OwnVoiceModelState
    data object Installed : OwnVoiceModelState
    data class Failed(val reason: OwnVoiceFailure) : OwnVoiceModelState
}

sealed interface OwnVoiceRecording {
    data object Idle : OwnVoiceRecording
    data class Recording(val level: Float, val seconds: Int) : OwnVoiceRecording
    data class Review(val check: OwnVoiceSampleCheck, val seconds: Int, val playing: Boolean) : OwnVoiceRecording
    data object MicrophoneFailed : OwnVoiceRecording
}

data class OwnVoiceUiState(
    val availability: OwnVoiceAvailability = OwnVoiceAvailability.Hidden,
    val model: OwnVoiceModelState = OwnVoiceModelState.NotInstalled,
    val hasSample: Boolean = false,
    val samplePlaying: Boolean = false,
    val recording: OwnVoiceRecording = OwnVoiceRecording.Idle,
    val deleting: Boolean = false,
    /** Parrot Cloud could not be reached for the last sync of the recording; it tries again by itself. */
    val syncFailed: Boolean = false,
)

/** What the Voices sheet's "Your own voice" card talks to. Only Android has one; elsewhere the card is not shown. */
interface OwnVoiceFeature {
    val state: StateFlow<OwnVoiceUiState>

    /** Looks at the phone again and syncs the recording with Parrot Cloud. */
    fun refresh()
    fun downloadModel()
    fun cancelDownload()
    fun startRecording()
    fun stopRecording()
    fun discardRecording()
    fun saveRecording()
    fun playReview()
    fun playSample()
    fun stopPlayback()
    fun deleteVoice()

    /** "Try again" after the voice was turned off because loading it took the app down twice in a row. */
    fun tryLoadAgain()
}

/** The microphone permission, asked from the screen that needs it. */
interface MicrophonePermission {
    fun isGranted(): Boolean
    fun request(onResult: (Boolean) -> Unit)
}

@Composable
internal expect fun rememberMicrophonePermission(): MicrophonePermission

/** Android's own-voice feature, or null where there is none (web, iPhone): then the card is not shown. */
@Composable
internal fun rememberOwnVoiceFeature(): OwnVoiceFeature? {
    val koin = getKoin()
    return remember(koin) { koin.getOrNull<OwnVoiceFeature>() }
}
