package com.retro99.reader.ui.playback

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.Uri
import coil3.disk.DiskCache
import coil3.fetch.Fetcher
import coil3.request.Options
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** RA-20 review: the lock screen's cover never starts a network request and is at most 600 px. */
class CoverPngTest {
    private val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "cover-png-test-${Random.nextLong()}"
    private val diskCache = DiskCache.Builder().directory(directory).build()

    /** Counts every address request the loader would send; fetches nothing. */
    private class CountingFetcher : Fetcher.Factory<Uri> {
        var requests = 0

        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme == "http" || data.scheme == "https") requests++
            return null
        }
    }

    private val network = CountingFetcher()
    private val loader = ImageLoader.Builder(PlatformContext.INSTANCE)
        .components { add(network) }
        .diskCache { diskCache }
        .build()

    @AfterTest fun cleanup() = FileSystem.SYSTEM.deleteRecursively(directory)

    @Test
    fun `a cover only on the server gives no artwork and no request`() = runTest {
        val png = coverPngBytes("https://library.example/covers/1.jpg", cacheKey = "book-1", network = false, loader = loader)

        assertNull(png)
        assertEquals(0, network.requests, "the lock screen asked the server for the cover")
    }

    @Test
    fun `a cover the app cached under the book's key comes back at most 600 px without a request`() = runTest {
        val big = Surface.makeRasterN32Premul(1200, 900).makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        diskCache.openEditor("book-1")!!.apply {
            FileSystem.SYSTEM.write(data) { write(big) }
            FileSystem.SYSTEM.write(metadata) { }
        }.commit()

        val png = assertNotNull(
            coverPngBytes("https://library.example/covers/1.jpg", cacheKey = "book-1", network = false, loader = loader),
        )

        val image = Image.makeFromEncoded(png)
        assertTrue(image.width <= 600 && image.height <= 600, "artwork ${image.width}x${image.height}")
        assertEquals(0, network.requests, "the lock screen asked the server for the cover")
    }
}
