package com.retro99.reader.ui.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import com.retro99.base.CoverOverrideUrl
import com.retro99.base.toPngBytes
import kotlinx.coroutines.runBlocking
import java.io.File
import okio.Buffer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.random.Random
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** RA-38: a cover over 256 KB used to be dropped, so the media widget showed a placeholder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaArtworkTest {

    @Test
    fun largePngCoverBecomesSmallArtwork() {
        val random = Random(38)
        val pixels = IntArray(1400 * 2100) { 0xFF000000.toInt() or random.nextInt(0xFFFFFF) }
        val png = Bitmap.createBitmap(pixels, 1400, 2100, Bitmap.Config.ARGB_8888).toPngBytes()
        assertTrue(png.size > 1024 * 1024, "fixture is ${png.size} bytes")

        val artwork = assertNotNull(mediaArtwork(png, "test"))

        assertTrue(artwork.size <= MAX_EMBEDDED_ARTWORK_BYTES, "artwork is ${artwork.size} bytes")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(artwork, 0, artwork.size, bounds)
        assertTrue(maxOf(bounds.outWidth, bounds.outHeight) in 1..512, "artwork is ${bounds.outWidth}x${bounds.outHeight}")
    }

    @Test
    fun smallCoverIsKeptAsItIs() {
        val small = Bitmap.createBitmap(100, 150, Bitmap.Config.ARGB_8888).toPngBytes()
        assertSame(small, mediaArtwork(small, "test"))
    }

    @Test
    fun localFileCoverLoadsThroughTheAppImageLoader() = runBlocking {
        // D3: Android Auto used to fetch covers over HTTP only, so a file:// cover gave none.
        val context = ApplicationProvider.getApplicationContext<Context>()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).build())
        val file = File(context.filesDir, "imported_covers/cover.png").apply { parentFile?.mkdirs() }
        file.writeBytes(Bitmap.createBitmap(600, 900, Bitmap.Config.ARGB_8888).toPngBytes())

        val artwork = assertNotNull(loadMediaArtwork(context, "file://${file.absolutePath}", "test"))

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(artwork, 0, artwork.size, bounds)
        assertTrue(maxOf(bounds.outWidth, bounds.outHeight) in 1..MEDIA_ARTWORK_MAX_SIDE_PX)
    }

    @Test
    fun editedParrotCoverLoadsThroughTheAppImageLoader() = runBlocking {
        // The app's image loader reads parrot-cover: from the database; a stand-in fetcher plays it here.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val asked = mutableListOf<String>()
        val png = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888).toPngBytes()
        val loader = ImageLoader.Builder(context).components {
            add(
                Fetcher.Factory<Uri> { data, options, _ ->
                    if (!CoverOverrideUrl.isOverride(data.toString())) return@Factory null
                    Fetcher {
                        asked += data.toString()
                        SourceFetchResult(
                            source = ImageSource(Buffer().write(png), options.fileSystem),
                            mimeType = "image/png",
                            dataSource = DataSource.DISK,
                        )
                    }
                },
            )
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        val cover = CoverOverrideUrl.of("book-1", 7)

        assertNotNull(loadMediaArtwork(context, cover, "test"))
        assertEquals(listOf(cover), asked)
        assertNull(loadMediaArtwork(context, null, "test"))
    }

    @Test
    fun onlyCoverStorageFilesAndKnownSchemesAreRead() {
        // A server's coverUrl must not make the app read any local image for connected controllers.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val covers = File(context.filesDir, "imported_covers")
        val inside = File(covers, "book.png")

        assertEquals(inside.canonicalFile, mediaArtworkSource(context, "file://${inside.absolutePath}"))
        assertNull(mediaArtworkSource(context, "file://${File(context.cacheDir, "cover.png").absolutePath}"))
        assertNull(mediaArtworkSource(context, "file://${covers.absolutePath}/../databases/secret.png"))
        assertNull(mediaArtworkSource(context, "file://${covers.absolutePath}"))
        assertNull(mediaArtworkSource(context, "file:///sdcard/DCIM/photo.jpg"))
        assertNull(mediaArtworkSource(context, "content://media/external/images/1"))
        assertNull(mediaArtworkSource(context, "android.resource://com.retro99.parrot/1"))
        assertEquals("https://abs.example/cover.jpg", mediaArtworkSource(context, "https://abs.example/cover.jpg"))
        assertEquals("http://10.0.2.2:13378/cover", mediaArtworkSource(context, "http://10.0.2.2:13378/cover"))
        val edited = CoverOverrideUrl.of("book-1", 7)
        assertEquals(edited, mediaArtworkSource(context, edited))
    }

    @Test
    fun coverOverTheByteCapGivesNoArtwork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val png = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).toPngBytes()
        fun padded(extra: Int) = Buffer().write(png).write(ByteArray(extra))
        // Control: the same PNG with trailing bytes under the cap still decodes.
        SingletonImageLoader.setUnsafe(stubLoader(context) { padded(1024) })
        assertNotNull(loadMediaArtwork(context, "https://abs.example/padded.png", "test"))

        SingletonImageLoader.setUnsafe(stubLoader(context) { padded(MAX_DOWNLOADED_COVER_BYTES.toInt()) })
        assertNull(loadMediaArtwork(context, "https://abs.example/huge.png", "test"))
    }

    @Test
    fun slowCoverGivesUpAfterTenSeconds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SingletonImageLoader.setUnsafe(stubLoader(context) { kotlinx.coroutines.awaitCancellation() })
        val started = System.nanoTime()

        assertNull(loadMediaArtwork(context, "https://abs.example/slow.png", "test"))
        assertTrue(System.nanoTime() - started < 20_000_000_000L)
    }

    private fun stubLoader(context: Context, body: suspend () -> Buffer) = ImageLoader.Builder(context).components {
        add(
            Fetcher.Factory<Uri> { _, options, _ ->
                Fetcher {
                    SourceFetchResult(
                        source = ImageSource(body(), options.fileSystem),
                        mimeType = "image/png",
                        dataSource = DataSource.NETWORK,
                    )
                }
            },
        )
    }.build()

    @Test
    fun undecodableCoverGivesNoArtworkAndNoCrash() {
        assertNull(mediaArtwork(ByteArray(MAX_EMBEDDED_ARTWORK_BYTES + 1) { 9 }, "test"))
    }

    @Test
    fun shrinkingLeavesTheCallersBitmapUsable() {
        // The caller's bitmap can be the image loader's cached one: never recycled here.
        val bitmap = Bitmap.createBitmap(1400, 2100, Bitmap.Config.ARGB_8888)
        assertNotNull(bitmap.toMediaArtwork("test"))
        assertFalse(bitmap.isRecycled)
    }
}
