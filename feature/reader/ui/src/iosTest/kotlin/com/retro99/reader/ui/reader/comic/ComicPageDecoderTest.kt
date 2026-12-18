package com.retro99.reader.ui.reader.comic

import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import coil3.size.Scale
import coil3.size.Size
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class ComicPageDecoderTest {
    // A 24x36 red AVIF made with macOS sips.
    private val avif = Base64.decode("AAAAIGZ0eXBhdmlmAAAAAE1pUHJhdmlmbWlhZm1pZjEAAAEhbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAcGljdAAAAAAAAAAAAAAAAAAAAAAkZGluZgAAABxkcmVmAAAAAAAAAAEAAAAMdXJsIAAAAAEAAAAOcGl0bQAAAAAAAQAAACNpaW5mAAAAAAABAAAAFWluZmUCAAAAAAEAAGF2MDEAAAAAgWlwcnAAAABgaXBjbwAAABNjb2xybmNseAACAAIABoAAAAAMY2xsaQDLAEAAAAAUaXNwZQAAAAAAAAAYAAAAJAAAAAlpcm90AAAAABBwaXhpAAAAAAMICAgAAAAMYXYxQ4EADAAAAAAZaXBtYQAAAAAAAAABAAEGgQIDBYaEAAAAHmlsb2MAAAAARAAAAQABAAAAAQAAAVEAAAAxAAAAAW1kYXQAAAAAAAAAQRIACg0AAAACLeM//gQICBoQMh4QAZIACCCCIOnXUYE9ZeAsYDqZh2xXa3q5C+AwIsA=")

    @Test
    fun `an AVIF page decodes at full size when shown larger`() {
        val bitmap = assertNotNull(decodeWithImageIo(avif) { _, _ -> null })
        assertEquals(24, bitmap.width)
        assertEquals(36, bitmap.height)
    }

    @Test
    fun `an AVIF page decodes at the width it is shown`() {
        val options = Options(PlatformContext.INSTANCE, size = Size(Dimension(12), Dimension.Undefined), scale = Scale.FIT)
        assertEquals(18, maxPixelSize(24, 36, options))
        val bitmap = assertNotNull(decodeWithImageIo(avif) { w, h -> maxPixelSize(w, h, options) })
        assertEquals(12, bitmap.width)
        assertEquals(18, bitmap.height)
    }

    @Test
    fun `a page shown larger than it is keeps its own size`() {
        val options = Options(PlatformContext.INSTANCE, size = Size(1200, 1800), scale = Scale.FIT)
        assertNull(maxPixelSize(24, 36, options))
    }

    @Test
    fun `only HEIF family pages go through ImageIO`() {
        assertTrue(isHeifFamily(avif))
        assertFalse(isHeifFamily(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)))
        assertFalse(isHeifFamily(ByteArray(0)))
    }

    @Test
    fun `a broken AVIF fails the decode so the placeholder shows`() {
        val broken = avif.copyOf(40)
        assertNull(decodeWithImageIo(broken) { _, _ -> null })
        val result = SourceFetchResult(ImageSource(Buffer().write(broken), FileSystem.SYSTEM), null, DataSource.MEMORY)
        val decoder = ImageIoDecoder(result, Options(PlatformContext.INSTANCE))
        assertFailsWith<IllegalStateException> { runBlocking { decoder.decode() } }
    }
}
