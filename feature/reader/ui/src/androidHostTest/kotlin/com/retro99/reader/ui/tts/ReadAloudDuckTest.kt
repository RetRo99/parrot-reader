package com.retro99.reader.ui.tts

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.reader.ui.playback.ForegroundServiceController
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.reader.ui.playback.newPlaybackPlayer
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** QA-BUG-1078: a transient duck must not pause the voice; a transient or full loss still does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadAloudDuckTest {
    private lateinit var player: ExoPlayer

    /** Built by the base tests only: a wiring test must read the focus request of its own player, not this one's. */
    private fun startBase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        player = ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(spokenAudioAttributes(), true)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(silentWav(context))))
            prepare()
            playWhenReady = true
        }
        // The player runs on its own thread: wait until it holds focus.
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (shadowOf(context.getSystemService(AudioManager::class.java)).lastAudioFocusRequest != null) return@repeat
            Thread.sleep(50)
        }
    }

    @After
    fun tearDown() {
        if (this::player.isInitialized) player.release()
    }

    /** One minute of 8 kHz 16-bit mono silence: raw PCM needs no codec. */
    private fun silentWav(context: Context): File {
        val data = ByteArray(8000 * 2 * 60)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data.size)
        return File(context.cacheDir, "silence.wav").apply { writeBytes(header.array() + data) }
    }

    private fun focusChange(change: Int) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val request = shadowOf(context.getSystemService(AudioManager::class.java)).lastAudioFocusRequest
        assertNotNull(request, "the player asked for no audio focus")
        assertNotNull(request.listener, "no focus listener").onAudioFocusChange(change)
        // The player applies the change on its own thread: give it time before reading the state.
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
    }

    @Test
    fun `a transient duck does not pause the voice`() {
        startBase()
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(player.playWhenReady, "the duck paused the voice")
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, player.playbackSuppressionReason, "the duck suppressed the voice")
        focusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(player.playWhenReady)
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, player.playbackSuppressionReason)
    }

    @Test
    fun `a transient loss pauses the voice`() {
        startBase()
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS, player.playbackSuppressionReason)
        focusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, player.playbackSuppressionReason, "it did not go on after the loss")
    }

    @Test
    fun `a full loss pauses the voice`() {
        startBase()
        focusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(false, player.playWhenReady)
    }

    @Test
    fun `a plain spoken player on the shared attributes goes on ducked and pauses on a transient loss`() {
        startBase()
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(player.playWhenReady, "the duck paused the player")
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, player.playbackSuppressionReason, "the duck suppressed the player")
        focusChange(AudioManager.AUDIOFOCUS_GAIN)
        focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS, player.playbackSuppressionReason)
    }

    /** Plays the real player of one build site and ducks it: fails on speech attributes or on no focus request. */
    private fun assertBuiltPlayerDucks(site: String, built: ExoPlayer) {
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            built.setMediaItem(MediaItem.fromUri(Uri.fromFile(silentWav(context))))
            built.prepare()
            built.playWhenReady = true
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idle()
                if (shadowOf(context.getSystemService(AudioManager::class.java)).lastAudioFocusRequest != null) return@repeat
                Thread.sleep(50)
            }
            focusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            assertTrue(built.playWhenReady, "$site: the duck paused it")
            assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, built.playbackSuppressionReason, "$site: the duck suppressed it")
        } finally {
            built.release()
        }
    }

    @Test
    fun `the media service builds its player so a duck does not pause it`() {
        assertBuiltPlayerDucks("service", newPlaybackPlayer(ApplicationProvider.getApplicationContext()))
    }

    @Test
    fun `read aloud builds its local player so a duck does not pause it`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = ExoTtsEnginePlayerProvider(context, MediaPlaybackController(), ForegroundServiceController(context, RecordingAnalytics()))
        assertBuiltPlayerDucks("local", (provider.createLocalPlayer() as ExoTtsEnginePlayer).player)
    }

    @Test
    fun `the word player builds its player so a duck does not pause it`() {
        assertBuiltPlayerDucks("word", TtsWordPlayer(ApplicationProvider.getApplicationContext()).ensurePlayer())
    }

    @Test
    fun `the preview player builds its player so a duck does not pause it`() {
        val preview = TtsPreviewPlayer(ApplicationProvider.getApplicationContext(), RecordingAnalytics(), unused())
        assertBuiltPlayerDucks("preview", preview.ensurePlayer())
    }

    @Test
    fun `wrapping the service player for read aloud does not change its attributes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = ExoTtsEnginePlayerProvider(context, MediaPlaybackController(), ForegroundServiceController(context, RecordingAnalytics()))
        val service = newPlaybackPlayer(context)
        val before = service.audioAttributes
        provider.wrap(service)
        assertEquals(before, service.audioAttributes)
        service.release()
    }

    /** A class allocated without its constructor: the preview player never touches the generator when only a player is built. */
    private inline fun <reified T : Any> unused(): T {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, T::class.java) as T
    }
}
