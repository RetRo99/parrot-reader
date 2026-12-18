package com.retro99.reader.ui.audiobook

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** RA-38: an audiobook's cover was never loaded into its media metadata. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudiobookArtworkTest {

    private val cover = byteArrayOf(1, 2, 3)

    @Test
    fun coverIsLoadedOncePerBookAndShown() = runTest {
        val loads = mutableListOf<String>()
        val shown = mutableListOf<ByteArray>()
        val artwork = AudiobookArtwork(this, { url -> loads += url; cover }, { shown += it }, loadContext = coroutineContext)

        artwork.setBook("pocahontas", "https://abs/cover.jpg")
        advanceUntilIdle()
        // Again for the same book, as when its tracks are set anew: shown again, not loaded again.
        artwork.setBook("pocahontas", "https://abs/cover.jpg")
        advanceUntilIdle()

        assertEquals(listOf("https://abs/cover.jpg"), loads)
        assertEquals(2, shown.size)
        assertContentEquals(cover, shown.first())
    }

    @Test
    fun failedLoadShowsNoneAndDoesNotCrash() = runTest {
        val shown = mutableListOf<ByteArray>()
        var loads = 0
        val artwork = AudiobookArtwork(this, { loads++; error("HTTP 500") }, { shown += it }, loadContext = coroutineContext)

        artwork.setBook("pocahontas", "https://abs/cover.jpg")
        advanceUntilIdle()

        assertEquals(1, loads)
        assertTrue(shown.isEmpty())
    }

    @Test
    fun bookWithoutCoverLoadsNothing() = runTest {
        var loads = 0
        val artwork = AudiobookArtwork(this, { loads++; cover }, { }, loadContext = coroutineContext)
        artwork.setBook("pocahontas", null)
        advanceUntilIdle()
        assertEquals(0, loads)
    }

    @Test
    fun cancelStopsALoadStillPending() = runTest {
        val shown = mutableListOf<ByteArray>()
        val release = CompletableDeferred<Unit>()
        val artwork = AudiobookArtwork(this, { release.await(); cover }, { shown += it }, loadContext = coroutineContext.minusKey(Job)) // as Dispatchers.IO: no Job of its own
        artwork.setBook("pocahontas", "https://abs/cover.jpg")
        advanceUntilIdle()

        artwork.cancel() // the host is released
        release.complete(Unit)
        advanceUntilIdle()

        assertTrue(shown.isEmpty())
    }

    @Test
    fun coverFinishingAfterAnotherPlayerTookOverChangesNothing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = ExoPlayer.Builder(context).build()
        try {
            val readAloud = MediaItem.Builder().setUri("file:///tts/1.wav").setMediaId("sentence-1").build()
            val audiobook = MediaItem.Builder().setUri("file:///books/1.mp3").setMediaId("1.mp3").setTag(AudiobookTrackTag).build()
            player.setMediaItems(listOf(readAloud, audiobook))

            showArtworkOn(player, cover, "test")

            assertNull(player.getMediaItemAt(0).mediaMetadata.artworkData)
            assertContentEquals(cover, player.getMediaItemAt(1).mediaMetadata.artworkData)
        } finally {
            player.release()
        }
    }
}
