package com.retro99.reader.ui.media

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reader's own seek to a held start against the person's seeks (round 7): the player reports the reader's seek through
 * the listener after seekTo returned, maybe clamped to the file's length; only the first SEEK report after it is the reader's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileEndSeekListenerTest {

    private val hold = FileEndHold()
    private var lengthMs: Long? = null
    private var holdsEnded = 0
    private val listener = FileEndSeekListener(hold, { lengthMs }) { holdsEnded++ }
    private var player: ExoPlayer? = null

    private fun position(track: Int, ms: Long) = Player.PositionInfo(null, track, null, null, track, ms, ms, C.INDEX_UNSET, C.INDEX_UNSET)

    /** The player's SEEK report arriving through the listener, after the seek call returned. */
    private fun seekReported(ms: Long) = listener.onPositionDiscontinuity(position(0, 0L), position(0, ms), Player.DISCONTINUITY_REASON_SEEK)

    @After
    fun release() {
        player?.release()
    }

    @Test
    fun `the reader's own seek reported clamped after it returned keeps the repair and a later user seek ends it`() {
        // ch2 stored at 60000 in its own 37567 ms file; the file's length came while the seek was on its way.
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.ownSeek(track = 0, targetMs = 60_000L) // seekChapter, before player.seekTo; then it returns
        lengthMs = 37_567L
        seekReported(37_567L) // the report arrives, clamped to the file's length
        assertTrue(hold.repairArmed, "the clamped report of the reader's own seek dropped the repair")
        assertEquals(0 to 0L, hold.lengthKnown(0, 37_567L))

        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.ownSeek(track = 0, targetMs = 60_000L)
        seekReported(37_567L)
        seekReported(20_000L) // the person drags the bar
        assertFalse(hold.repairArmed)
        assertEquals(1, holdsEnded)
    }

    @Test
    fun `a seek to the held start by someone else after the reader's own report is the person's`() {
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.ownSeek(track = 0, targetMs = 60_000L)
        seekReported(60_000L) // the reader's own
        assertTrue(hold.repairArmed)
        seekReported(60_000L) // the same place, from the notification or a key
        assertFalse(hold.repairArmed)
    }

    @Test
    fun `with a real player the reader's own seek keeps the hold and the person's later seek ends it`() {
        val exo = ExoPlayer.Builder(ApplicationProvider.getApplicationContext<android.content.Context>()).build().also { player = it }
        exo.addListener(listener)
        exo.setMediaItem(MediaItem.fromUri("file:///nothing/ch2.mp3"))
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        seekToHeldStart(exo, hold, track = 0, startMs = 60_000L)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(hold.repairArmed)
        exo.seekTo(0, 20_000L) // the person's seek
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(hold.repairArmed)
        assertEquals(1, holdsEnded)
    }

    @Test
    fun `a closed reader leaves nothing waiting for a length`() {
        // QA-BUG-0252.
        hold.arm(track = 0, startMs = 60_000L, chapterStartInFileMs = 0L)
        hold.clear()
        assertFalse(hold.repairArmed)
        assertFalse(hold.holding)
    }
}
