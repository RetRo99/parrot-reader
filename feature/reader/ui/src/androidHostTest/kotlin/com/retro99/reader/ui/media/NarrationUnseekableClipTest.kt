package com.retro99.reader.ui.media

import android.content.Context
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NarrationUnseekableClipTest {
    @Test
    fun `an unindexed local AAC source prepares a bounded narration visit`() {
        assertPreparedVisit(startMs = 2_000, endMs = 3_000, initialPositionMs = 0)
    }

    @Test
    fun `an unindexed AAC source can start at a saved offset deep into the file`() {
        assertPreparedVisit(startMs = 3_500, endMs = 4_000, initialPositionMs = 250)
    }

    private fun assertPreparedVisit(startMs: Long, endMs: Long, initialPositionMs: Long) {
        val audio = javaClass.getResourceAsStream("/narration/unindexed-aac.m4a")!!.use { it.readBytes() }
        val clip = MediaOverlayClip(Url("chapter.xhtml")!!, "last", Url("unindexed-aac.m4a")!!, startMs / 1_000.0, endMs / 1_000.0)
        val window = NarrationWindow(listOf(clip))
        val item = MediaItem.Builder().setUri("file:///unindexed-aac.m4a").setTag(window).build()
        val source = ProgressiveMediaSource.Factory { ByteArrayDataSource(audio) }.createMediaSource(item)
        val player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext<Context>()).build()
        try {
            player.setMediaSource(window.clip(source), initialPositionMs)
            player.prepare()
            val main = shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + 10_000_000_000L
            while (player.playbackState != Player.STATE_READY && player.playerError == null && System.nanoTime() < deadline) {
                main.idleFor(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10L)
            }
            assertNull(player.playerError, player.playerError?.cause.toString())
            assertEquals(Player.STATE_READY, player.playbackState)
            assertFalse(player.isCurrentMediaItemSeekable)
            assertEquals(endMs - startMs, player.duration)
            assertEquals(startMs + initialPositionMs, player.narrationFilePositionMs())
            assertEquals(endMs, player.narrationFileEndMs())
        } finally {
            player.release()
        }
    }
}
