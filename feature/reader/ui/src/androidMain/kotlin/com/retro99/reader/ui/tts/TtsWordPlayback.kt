package com.retro99.reader.ui.tts

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.playback.MediaPlaybackController
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class FileWordAudioClip(val file: File) : WordAudioClip

/**
 * Lean single-clip player for spoken words: a private ExoPlayer with no MediaSession and no
 * analytics, kept apart from [TtsPreviewPlayer] so the word path never feeds the Voices-sheet
 * state or the narration loading indicator.
 */
@Scope(ReaderScope::class)
@Scoped
class TtsWordPlayer(
    @Provided private val context: Context,
) : WordPlayer {

    private var player: ExoPlayer? = null
    private var pending: CompletableDeferred<Unit>? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) finish()
        }

        override fun onPlayerError(error: PlaybackException) {
            finish()
        }
    }

    override suspend fun play(clip: WordAudioClip, speed: Float) {
        val file = (clip as? FileWordAudioClip)?.file ?: return
        if (!file.isFile) return
        val completion = CompletableDeferred<Unit>()
        pending = completion
        ensurePlayer().apply {
            setMediaItem(
                MediaItem.Builder()
                    .setMediaId("tts-word")
                    .setUri(Uri.fromFile(file))
                    .build(),
            )
            playbackParameters = PlaybackParameters(speed)
            TtsTrace.log("word.start", "speed" to speed)
            prepare()
            play()
        }
        completion.await()
    }

    override fun stop() {
        player?.stop()
        player?.clearMediaItems()
        finish()
    }

    private fun finish() {
        pending?.complete(Unit)
        pending = null
    }

    internal fun ensurePlayer(): ExoPlayer {
        player?.let { currentPlayer -> return currentPlayer }
        return newSpokenPlayer(context).also { wordPlayer ->
            wordPlayer.addListener(playerListener)
            player = wordPlayer
        }
    }

    override fun close() {
        stop()
        player?.removeListener(playerListener)
        player?.release()
        player = null
    }
}

/**
 * Word synthesis through the shared audio cache. While a word is synthesized, sentence
 * prefetch is held and queued prefetch past the next sentence is dropped, so the word takes
 * the single synthesis permit ahead of read-aloud's backlog. The sentence that plays next is
 * never cancelled.
 */
class TtsWordAudioSource(
    private val audioGenerator: TtsAudioGenerator,
    private val engine: TtsReadAloudEngine,
) : WordAudioSource {

    override suspend fun synthesize(text: String, voiceId: String, rate: Float): WordAudioClip? {
        withContext(Dispatchers.IO) {
            audioGenerator.findCached(text = text, voiceId = voiceId, rate = rate, pitch = WORD_PITCH)
                ?.let { prepareWordClipFile(it) }
        }?.let { return FileWordAudioClip(it.toFile()) }
        engine.holdPrefetchForWord()
        try {
            val result = audioGenerator.synthesize(
                text = text,
                voiceId = voiceId,
                rate = rate,
                pitch = WORD_PITCH,
                // shortcut: speak-word has no book language, so Supertonic says the word as English; RA-62 left it.
                language = null,
            )
            val file = result.file ?: return null
            if (result.status != TtsSynthesisStatus.SUCCESS) return null
            return withContext(Dispatchers.IO) {
                if (file.toFile().exists()) FileWordAudioClip(prepareWordClipFile(file).toFile()) else null
            }
        } finally {
            engine.resumePrefetchAfterWord()
        }
    }

    private companion object {
        const val WORD_PITCH = 1f
    }
}

/** Recorded narration and the audiobook share the service player, so one interruption covers both. */
class MediaPlaybackWordInterruption(
    private val mediaPlaybackController: MediaPlaybackController,
) : WordAudioInterruption {

    override fun isPlayingNow(): Boolean = mediaPlaybackController.isPlaying.value

    override fun pause() {
        mediaPlaybackController.pause()
    }

    override fun resume() {
        mediaPlaybackController.play()
    }
}
