package com.retro99.onboarding.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.io.File

@Composable
actual fun rememberListenPlayer(): ListenPlayer {
    val context = LocalContext.current.applicationContext
    val player = remember { AndroidListenPlayer(context) }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

/** android.media.MediaPlayer over the clip copied to the cache. */
internal class AndroidListenPlayer(private val context: Context) : ListenPlayer {
    internal var mp: MediaPlayer? = null
    private var file: File? = null
    private var rate = 1f
    private var ended = false
    private var seeking: Double? = null
    private var failed = false

    override fun load(uri: String, bytes: ByteArray) {
        release()
        failed = false
        val f = File(context.cacheDir, "onboarding-listen.m4a").also { it.writeBytes(bytes) }
        file = f
        mp = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            setDataSource(f.path)
            setOnCompletionListener { ended = true }
            setOnSeekCompleteListener { seeking = null }
            // An error after load (a bad clip, a decoder that gives up) must reach the screen's fallback.
            setOnErrorListener { _, _, _ -> failed = true; true }
            prepare()
        }
    }

    private fun applyRate() {
        // Setting the speed on a paused player would start it on some versions, so only while playing.
        mp?.takeIf { it.isPlaying }?.playbackParams = PlaybackParams().setSpeed(rate)
    }

    override fun play() {
        val p = mp ?: return
        if (ended) { p.seekTo(0); ended = false }
        p.start()
        applyRate()
    }

    override fun pause() { mp?.takeIf { it.isPlaying }?.pause() }

    override fun seekTo(seconds: Double) {
        seeking = seconds
        ended = false
        mp?.seekTo((seconds * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    override fun setRate(rate: Float) { this.rate = rate; applyRate() }

    override val positionSec get() = seeking ?: if (ended) durationSec else (mp?.currentPosition ?: 0) / 1000.0
    override val durationSec get() = (mp?.duration ?: 0) / 1000.0
    override val isPlaying get() = !ended && mp?.isPlaying == true
    override val isEnded get() = ended
    override val hasFailed get() = failed

    override fun release() {
        runCatching { mp?.release() }
        mp = null
        failed = false
        file?.delete(); file = null
    }
}
