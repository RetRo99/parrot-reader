package com.retro99.reader.ui.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.ui.audiobook.AudiobookTrackTag
import androidx.media3.common.Player
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The audiobook power settings on the service's player: what is applied, to what, and the rewind on resume. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioExtrasAttachmentTest {

    private class FakeBoost : LoudnessBoost {
        val applied = mutableListOf<Int>()
        var released = false
        var failing = false
        override fun apply(audioSessionId: Int, millibels: Int) {
            applied += millibels
            if (failing) throw IllegalStateException("effect gone")
        }
        override fun release() { released = true }
    }

    private lateinit var player: ExoPlayer
    private val extras = MutableStateFlow(AudioExtras())
    private val boost = FakeBoost()
    private var audiobook = true
    private var bookKey: String? = "book-1"
    private val preferences = InMemoryPreferences()
    private var time = 0L
    private val scope = TestScope(UnconfinedTestDispatcher())
    private lateinit var attachment: AudioExtrasAttachment

    @Before
    fun setUp() {
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        player.setMediaItem(track("none.mp3"))
        player.seekTo(100_000L)
        attachment = newAttachment()
        idle()
    }

    private fun track(name: String) =
        MediaItem.Builder().setUri("file:///$name").setTag(AudiobookTrackTag).build()

    private fun newAttachment() = AudioExtrasAttachment(
        player, extras, scope, { audiobook }, boost, { time }, preferences, { bookKey }, UnconfinedTestDispatcher(),
    )

    @After
    fun tearDown() {
        attachment.release()
        player.release()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun play() { player.play(); idle() }
    private fun pauseFor(ms: Long) { player.pause(); idle(); time += ms }

    @Test
    fun `skip silence follows the setting for an audiobook`() {
        assertFalse(player.skipSilenceEnabled)
        extras.value = AudioExtras(skipSilence = true)
        assertTrue(player.skipSilenceEnabled)
        extras.value = AudioExtras(skipSilence = false)
        assertFalse(player.skipSilenceEnabled)
    }

    @Test
    fun `skip silence stays off when what plays is not an audiobook`() {
        audiobook = false
        extras.value = AudioExtras(skipSilence = true)
        assertFalse(player.skipSilenceEnabled)
        audiobook = true
        attachment.refresh()
        assertTrue(player.skipSilenceEnabled)
        audiobook = false
        attachment.refresh()
        assertFalse(player.skipSilenceEnabled)
    }

    @Test
    fun `the boost is asked in millibels for an audiobook and zero for anything else`() {
        extras.value = AudioExtras(volumeBoostDb = 6)
        assertEquals(600, boost.applied.last())
        audiobook = false
        attachment.refresh()
        assertEquals(0, boost.applied.last())
        audiobook = true
        extras.value = AudioExtras(volumeBoostDb = 3)
        assertEquals(300, boost.applied.last())
    }

    @Test
    fun `release gives the effect back`() {
        attachment.release()
        assertTrue(boost.released)
    }

    @Test
    fun `a pause of 40 seconds rewinds the resume by 5 seconds`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        play()
        assertEquals(95_000L, player.currentPosition)
    }

    @Test
    fun `a pause of 20 seconds does not rewind`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(20_000L)
        play()
        assertEquals(100_000L, player.currentPosition)
    }

    @Test
    fun `a pause of 11 minutes rewinds the resume by 15 seconds`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(11 * 60_000L)
        play()
        assertEquals(85_000L, player.currentPosition)
    }

    @Test
    fun `smart rewind off leaves the resume where it paused`() {
        play()
        pauseFor(40_000L)
        play()
        assertEquals(100_000L, player.currentPosition)
    }

    @Test
    fun `a seek while paused is not rewound`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        player.seekTo(200_000L)
        idle()
        play()
        assertEquals(200_000L, player.currentPosition)
    }

    @Test
    fun `the rewind stops at the start of the track`() {
        extras.value = AudioExtras(smartRewind = true)
        player.seekTo(2_000L)
        play()
        pauseFor(40_000L)
        play()
        assertEquals(0L, player.currentPosition)
    }

    @Test
    fun `nothing is rewound when what plays is not an audiobook`() {
        extras.value = AudioExtras(smartRewind = true)
        audiobook = false
        play()
        pauseFor(40_000L)
        play()
        assertEquals(100_000L, player.currentPosition)
    }

    @Test
    fun `a new playlist forgets the last pause`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        player.setMediaItem(track("other.mp3"))
        player.seekTo(50_000L)
        idle()
        play()
        assertEquals(50_000L, player.currentPosition)
    }

    @Test
    fun `a boost that throws does not crash and is not tried again`() {
        boost.failing = true
        extras.value = AudioExtras(volumeBoostDb = 6)
        val tries = boost.applied.size
        attachment.refresh()
        extras.value = AudioExtras(volumeBoostDb = 3)
        assertEquals(tries, boost.applied.size)
    }

    @Test
    fun `a pause then a restart still rewinds the resume of the same book`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        attachment.release()
        // the process died: a new service player at the saved place
        player.release()
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        player.setMediaItem(track("none.mp3"))
        player.seekTo(100_000L)
        attachment = newAttachment()
        idle()
        play()
        assertEquals(95_000L, player.currentPosition)
    }

    @Test
    fun `a restart that restores the saved place after Play still rewinds`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        player.seekTo(17_000L)
        idle()
        pauseFor(40_000L)
        attachment.release()
        player.release()
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        player.setMediaItem(track("none.mp3"))
        attachment = newAttachment()
        idle()
        play()
        // the app restores a saved place a few seconds behind the pause, after Play
        RestoreSeekMark.set(0, 14_000L, time)
        player.seekTo(14_000L)
        idle()
        assertEquals(9_000L, player.currentPosition)
    }

    @Test
    fun `a pause then a restart into another book does not rewind`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        attachment.release()
        player.release()
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        player.setMediaItem(track("none.mp3"))
        player.seekTo(100_000L)
        bookKey = "book-2"
        attachment = newAttachment()
        idle()
        play()
        assertEquals(100_000L, player.currentPosition)
    }

    @Test
    fun `a transient audio focus loss of 40 seconds rewinds the resume by 5 seconds`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        attachment.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        time += 40_000L
        attachment.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertEquals(95_000L, player.currentPosition)
    }

    @Test
    fun `a transient audio focus loss of 10 seconds does not rewind`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        attachment.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        time += 10_000L
        attachment.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertEquals(100_000L, player.currentPosition)
    }

    private fun restartAtZero() {
        attachment.release()
        player.release()
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        player.setMediaItem(track("none.mp3"))
        attachment = newAttachment()
        idle()
    }

    @Test
    fun `a restart that restores the saved place before Play still rewinds`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        player.seekTo(17_000L)
        idle()
        pauseFor(40_000L)
        restartAtZero()
        // the app restores a saved place a few seconds behind the pause, still paused
        RestoreSeekMark.set(0, 14_000L, time)
        player.seekTo(14_000L)
        idle()
        play()
        assertEquals(9_000L, player.currentPosition)
    }

    @Test
    fun `a seek of the person just after Play is not taken for the restore`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        player.seekTo(17_000L)
        idle()
        pauseFor(40_000L)
        restartAtZero()
        play()
        player.seekTo(20_000L)
        idle()
        assertEquals(20_000L, player.currentPosition)
    }

    @Test
    fun `a back-seek of the person just after Play is not taken for the restore`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        player.seekTo(17_000L)
        idle()
        pauseFor(40_000L)
        restartAtZero()
        play()
        // the person's own seek a few seconds behind the pause, inside the restore window
        player.seekTo(14_000L)
        idle()
        assertEquals(14_000L, player.currentPosition)
    }

    @Test
    fun `a back-seek of the person while paused after a restart drops the pause`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        player.seekTo(17_000L)
        idle()
        pauseFor(40_000L)
        restartAtZero()
        player.seekTo(14_000L)
        idle()
        play()
        assertEquals(14_000L, player.currentPosition)
    }

    @Test
    fun `a deleted book's stored pause is dropped at once`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        assertTrue(preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.AudioLastPause) != null)
        com.retro99.books.domain.ReadAloudPlaceForgetting.tell("book-1")
        idle()
        assertEquals(null, preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.AudioLastPause))
        play()
        assertEquals(100_000L, player.currentPosition)
    }

    @Test
    fun `another book's deletion leaves the stored pause`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        com.retro99.books.domain.ReadAloudPlaceForgetting.tell("book-2")
        idle()
        assertTrue(preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.AudioLastPause) != null)
    }

    @Test
    fun `a restore that never happened does not mark a later seek of the person`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        player.seekTo(17_000L)
        idle()
        pauseFor(40_000L)
        restartAtZero()
        RestoreSeekMark.set(0, 14_000L, time)
        time += RestoreSeekMark.LIFETIME_MS + 1_000L
        play()
        player.seekTo(14_000L)
        idle()
        assertEquals(14_000L, player.currentPosition)
    }

    @Test
    fun `a restore announced for another place is not taken for the person's seek`() {
        RestoreSeekMark.set(0, 14_000L, time)
        assertFalse(RestoreSeekMark.consume(0, 15_000L, time))
        RestoreSeekMark.set(0, 14_000L, time)
        assertFalse(RestoreSeekMark.consume(1, 14_000L, time))
        RestoreSeekMark.set(0, 14_000L, time)
        assertTrue(RestoreSeekMark.consume(0, 14_000L, time + 500L))
        assertFalse(RestoreSeekMark.consume(0, 14_000L, time + 500L))
    }

    @Test
    fun `the stored pause is dropped when the book ends`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        assertTrue(preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.AudioLastPause) != null)
        attachment.onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(null, preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.AudioLastPause))
    }

    @Test
    fun `the stored pause is dropped when another book starts`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        pauseFor(40_000L)
        attachment.release()
        bookKey = "book-2"
        attachment = newAttachment()
        player.setMediaItem(track("other.mp3"))
        idle()
        assertEquals(null, preferences.getStringOrNull(com.retro99.preferences.api.PreferencesKey.AudioLastPause))
    }

    @Test
    fun `an unsuitable audio output is not a phone call and does not rewind`() {
        extras.value = AudioExtras(smartRewind = true)
        play()
        attachment.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT)
        time += 40_000L
        attachment.onPlaybackSuppressionReasonChanged(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        idle()
        assertEquals(100_000L, player.currentPosition)
    }

    @Test
    fun `a sleep timer fade lowers the volume while the boost stays on`() {
        extras.value = AudioExtras(volumeBoostDb = 6)
        val applied = boost.applied.size
        player.volume = 0.4f
        extras.value = AudioExtras(volumeBoostDb = 6, skipSilence = true)
        player.volume = 0.1f
        attachment.refresh()
        assertEquals(0.1f, player.volume)
        assertEquals(600, boost.applied.last())
        assertTrue(boost.applied.size > applied)
        assertFalse(boost.released)
    }

    @Test
    fun `an item that is not an audiobook track gets no skip silence or boost`() {
        player.setMediaItem(MediaItem.fromUri("file:///clip.mp3"))
        extras.value = AudioExtras(skipSilence = true, volumeBoostDb = 6)
        idle()
        assertFalse(player.skipSilenceEnabled)
        assertEquals(0, boost.applied.last())
        player.setMediaItem(track("book.mp3"))
        idle()
        assertTrue(player.skipSilenceEnabled)
        assertEquals(600, boost.applied.last())
    }
}
