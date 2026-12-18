package com.retro99.reader.ui.audiobook

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.retro99.server.api.audio.AudioChapter
import com.retro99.server.api.audio.ChapterTimeline
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0182: Next and Previous from the notification and the media keys move the audiobook by track, as its own buttons do. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudiobookSkipTest {

    @Test
    fun `next goes to the start of the next track`() {
        val player = TrackPlayer(index = 1, tag = AudiobookTrackTag)
        assertTrue(skipAudiobookTrack(player, forward = true))
        assertEquals(listOf(2 to 0L), player.seeks)
    }

    @Test
    fun `next on the last track stays put`() {
        val player = TrackPlayer(index = 2, tag = AudiobookTrackTag)
        assertTrue(skipAudiobookTrack(player, forward = true))
        assertEquals(emptyList(), player.seeks)
    }

    @Test
    fun `previous goes to the start of the previous track and on the first track to its own start`() {
        val player = TrackPlayer(index = 1, tag = AudiobookTrackTag)
        assertTrue(skipAudiobookTrack(player, forward = false))
        assertEquals(listOf(0 to 0L), player.seeks)
        val first = TrackPlayer(index = 0, tag = AudiobookTrackTag)
        assertTrue(skipAudiobookTrack(first, forward = false))
        assertEquals(listOf(0 to 0L), first.seeks)
    }

    @Test
    fun `items that are not the audiobook's are left to their own player`() {
        val player = TrackPlayer(index = 1, tag = "something else")
        assertFalse(skipAudiobookTrack(player, forward = true))
        assertEquals(emptyList(), player.seeks)
    }

    @After
    fun clearChapters() = AudiobookChapterNowPlaying.clear()

    // Three files of 100 s; chapters A 0-150 s, B 150-300 s (B starts 50 s into the second file).
    private val timeline = ChapterTimeline(
        listOf(AudioChapter("A", 0, 150_000), AudioChapter("B", 150_000, 300_000)),
        listOf(100_000L, 100_000L, 100_000L),
        3,
    )

    @Test
    fun `with chapters next goes to the next chapter's start even inside a file`() {
        val player = TrackPlayer(index = 0, tag = AudiobookTrackTag, position = 20_000)
        AudiobookChapterNowPlaying.set(player, timeline, "Book", "Author")
        assertTrue(skipAudiobookTrack(player, forward = true))
        assertEquals(listOf(1 to 50_000L), player.seeks)
    }

    @Test
    fun `with chapters next in the last chapter stays put`() {
        val player = TrackPlayer(index = 2, tag = AudiobookTrackTag, position = 10_000)
        AudiobookChapterNowPlaying.set(player, timeline, "Book", "Author")
        assertTrue(skipAudiobookTrack(player, forward = true))
        assertEquals(emptyList(), player.seeks)
    }

    @Test
    fun `with chapters previous restarts the chapter after three seconds and else goes back one`() {
        val later = TrackPlayer(index = 1, tag = AudiobookTrackTag, position = 60_000)
        AudiobookChapterNowPlaying.set(later, timeline, "Book", "Author")
        assertTrue(skipAudiobookTrack(later, forward = false))
        assertEquals(listOf(1 to 50_000L), later.seeks)
        val justIn = TrackPlayer(index = 1, tag = AudiobookTrackTag, position = 51_000)
        AudiobookChapterNowPlaying.set(justIn, timeline, "Book", "Author")
        assertTrue(skipAudiobookTrack(justIn, forward = false))
        assertEquals(listOf(0 to 0L), justIn.seeks)
    }

    @Test
    fun `the lock screen shows the chapter's title with the author and the book`() {
        val player = TrackPlayer(index = 1, tag = AudiobookTrackTag, position = 60_000)
        AudiobookChapterNowPlaying.set(player, timeline, "Book", "Author")
        val replaced = player.replaced.single().second
        assertEquals("B", replaced.mediaMetadata.title)
        assertEquals("Author", replaced.mediaMetadata.artist)
        assertEquals("Book", replaced.mediaMetadata.albumTitle)
        assertEquals(1, player.replaced.single().first)
    }

    @Test
    fun `clearing the chapters brings the track moves back`() {
        val player = TrackPlayer(index = 1, tag = AudiobookTrackTag, position = 60_000)
        AudiobookChapterNowPlaying.set(player, timeline, "Book", "Author")
        AudiobookChapterNowPlaying.set(player, null, "Book", null)
        assertTrue(skipAudiobookTrack(player, forward = true))
        assertEquals(listOf(2 to 0L), player.seeks)
    }

    @Test
    fun `chapters set for one book are ignored by another book's playlist`() {
        val first = TrackPlayer(index = 0, tag = AudiobookTrackTag, position = 20_000, book = "a")
        AudiobookChapterNowPlaying.set(first, timeline, "Book", null)
        val other = TrackPlayer(index = 0, tag = AudiobookTrackTag, position = 20_000, book = "b")
        assertTrue(skipAudiobookTrack(other, forward = true))
        assertEquals(listOf(1 to 0L), other.seeks) // the files' Next, not the chapter's 1 to 50 000
        assertEquals(emptyList(), other.replaced)
    }

    @Test
    fun `a chapter change only replaces the item's metadata and keeps its id and address and tag and makes no seek`() {
        val player = TrackPlayer(index = 1, tag = AudiobookTrackTag, position = 60_000)
        AudiobookChapterNowPlaying.set(player, timeline, "Book", "Author")
        val item = player.replaced.single().second
        assertEquals("02.mp3", item.mediaId)
        assertEquals("file:///book-/t1", item.localConfiguration?.uri.toString())
        assertTrue(item.localConfiguration?.tag === AudiobookTrackTag)
        assertEquals(emptyList(), player.seeks)
    }

    private class TrackPlayer(private val index: Int, private val tag: Any, private val position: Long = 0L, private val book: String = "") : SimpleBasePlayer(Looper.getMainLooper()) {
        val seeks = mutableListOf<Pair<Int, Long>>()
        val replaced = mutableListOf<Pair<Int, MediaItem>>()

        override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
            replaced += fromIndex to mediaItems.single()
            return Futures.immediateVoidFuture()
        }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(
                List(3) { position ->
                    MediaItemData.Builder("track-$position")
                        .setMediaItem(MediaItem.Builder().setMediaId("0${position + 1}.mp3").setUri("file:///book-$book/t$position").setTag(tag).build())
                        .build()
                },
            )
            .setCurrentMediaItemIndex(index)
            .setContentPositionMs(position)
            .setPlaybackState(Player.STATE_READY)
            .build()

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            seeks += (if (mediaItemIndex == androidx.media3.common.C.INDEX_UNSET) index else mediaItemIndex) to positionMs
            return Futures.immediateVoidFuture()
        }
    }
}
