package com.retro99.reader.ui.playback.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import com.retro99.base.CoverOverrideUrl
import com.retro99.base.toPngBytes
import java.io.File
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutoCoverArtTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val artwork = AutoCoverArt(context)
    private val png = Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888).toPngBytes()

    @Test fun `a replacement imported cover cannot change the image behind an earlier grant`() = runBlocking {
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).build())
        val covers = File(context.filesDir, "imported_covers").apply { mkdirs() }
        val inside = File(covers, "book.png").apply { writeBytes(png) }
        val outside = File(context.filesDir, "other.png").apply { writeBytes(png) }
        val first = assertNotNull(artwork.coverFile("file://$inside"))
        val firstBytes = first.readBytes()
        inside.writeBytes(Bitmap.createBitmap(20, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.toPngBytes())
        val replacement = assertNotNull(artwork.coverFile("file://$inside"))
        assertTrue(first != replacement)
        assertEquals(File(context.cacheDir, "auto-covers"), first.parentFile)
        assertContentEquals(firstBytes, first.readBytes())
        assertNull(artwork.coverFile("file://$covers/../${outside.name}"))
        assertNull(artwork.coverFile("file://$covers/missing.png"))
    }

    @Test fun `remote and edited covers share only a small opaque JPEG file`() = runBlocking {
        val loader = ImageLoader.Builder(context).components {
            add(Fetcher.Factory<Uri> { _, options, _ -> Fetcher {
                SourceFetchResult(ImageSource(Buffer().write(png), options.fileSystem), "image/png", DataSource.DISK)
            } })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        val remote = assertNotNull(artwork.coverFile("https://library.invalid/cover?id=private-book"))
        val edited = assertNotNull(artwork.coverFile(CoverOverrideUrl.of("private-book", 7)))
        assertEquals(remote, edited)
        assertEquals(File(context.cacheDir, "auto-covers"), remote.parentFile)
        assertTrue(remote.name.matches(Regex("[0-9a-f]{64}\\.jpg")))
        assertTrue(remote.length() in 1..256*1024)
        assertContentEquals(byteArrayOf(0xff.toByte(), 0xd8.toByte()), remote.readBytes().take(2).toByteArray())
    }
}
