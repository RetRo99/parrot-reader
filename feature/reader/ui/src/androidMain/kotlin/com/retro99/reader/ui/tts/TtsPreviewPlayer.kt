package com.retro99.reader.ui.tts

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.navigator.TtsPreviewState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

@Scope(ReaderScope::class)
@Scoped
class TtsPreviewPlayer(
    @Provided private val context: Context,
    @Provided private val analytics: Analytics,
    private val audioGenerator: TtsAudioGenerator,
) : TtsPreviewPlayback {

    private var player: ExoPlayer? = null

    private val mutableState = MutableStateFlow(TtsPreviewState.IDLE)
    override val state: StateFlow<TtsPreviewState> = mutableState.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                mutableState.value = TtsPreviewState.SPEAKING
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                stop()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            analytics.logException(error, DiagnosticContext(screen = "reader", operation = "tts_preview_playback", outcome = "failed"))
            stop()
        }
    }

    override suspend fun play(
        chunks: List<String>,
        voiceId: String?,
        rate: Float,
        pitch: Float,
    ): Boolean {
        stop()
        if (chunks.isEmpty()) return false
        mutableState.value = TtsPreviewState.LOADING

        val synthesisPitch = if (voiceId.neuralVoicePackage() != null) {
            DEFAULT_PLAYBACK_PITCH
        } else {
            pitch
        }
        val files = chunks.mapIndexed { index, chunk ->
            val result = audioGenerator.synthesize(
                text = chunk,
                voiceId = voiceId,
                rate = rate,
                pitch = synthesisPitch,
                // Parrot's own sample, not a book's text; the own voice reads English only, so it needs the sample's language.
                language = if (voiceId.isOwnVoice()) java.util.Locale.getDefault().language else null,
            )
            val file = result.file?.toFile()
            if (result.status != TtsSynthesisStatus.SUCCESS || file == null || !file.exists()) {
                analytics.logException(
                    IllegalStateException(
                        "TTS preview synthesis failed: ${result.status} ${result.error}",
                    ),
                    DiagnosticContext(screen = "reader", operation = "tts_preview_synthesis", outcome = "failed"),
                )
                stop()
                return false
            }
            file
        }

        val previewPlayer = ensurePlayer()
        previewPlayer.playbackParameters = previewPlaybackParameters(voiceId, rate, pitch)
        TtsTrace.log("preview.start", "voice" to voiceId, "synthesis" to TtsSpeechRate.synthesisRate(voiceId, rate), "speed" to previewPlayer.playbackParameters.speed)
        previewPlayer.setMediaItems(
            files.mapIndexed { index, file ->
                MediaItem.Builder()
                    .setMediaId("tts-preview:$index")
                    .setUri(Uri.fromFile(file))
                    .build()
            },
        )
        previewPlayer.prepare()
        previewPlayer.play()
        return true
    }

    override fun stop() {
        player?.stop()
        player?.clearMediaItems()
        mutableState.value = TtsPreviewState.IDLE
    }

    internal fun ensurePlayer(): ExoPlayer {
        player?.let { currentPlayer -> return currentPlayer }
        return newSpokenPlayer(context).also { previewPlayer ->
            previewPlayer.addListener(playerListener)
            player = previewPlayer
        }
    }

    override fun close() {
        stop()
        player?.removeListener(playerListener)
        player?.release()
        player = null
    }

    internal companion object {
        private const val DEFAULT_PLAYBACK_PITCH = 1f
        private const val MIN_PLAYBACK_PITCH = 0.25f
        private const val MAX_PLAYBACK_PITCH = 4f

        /** The preview plays as reading does: Supertonic above its synthesis cap is sped up by the player, pitch kept (RA-56). */
        fun previewPlaybackParameters(voiceId: String?, rate: Float, pitch: Float) = PlaybackParameters(
            TtsSpeechRate.playerSpeed(voiceId, rate),
            if (voiceId.neuralVoicePackage() != null) {
                pitch.coerceIn(MIN_PLAYBACK_PITCH, MAX_PLAYBACK_PITCH)
            } else {
                DEFAULT_PLAYBACK_PITCH
            },
        )
    }
}
