package com.retro99.reader.ui.reader.comic

import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.size.Scale
import coil3.size.pxOrElse
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.use
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Skia on iOS cannot decode AVIF (nor other HEIF-family pages), so those go through ImageIO. */
internal actual fun ImageRequest.Builder.comicPageDecoder(bytes: ByteArray): ImageRequest.Builder =
    if (isHeifFamily(bytes)) decoderFactory(ImageIoDecoder.Factory()) else this

/** An ISO-BMFF file ("....ftyp" header): AVIF, HEIC. */
internal fun isHeifFamily(bytes: ByteArray): Boolean =
    bytes.size >= 12 && bytes.decodeToString(4, 8) == "ftyp"

/** Decodes through ImageIO at the size the page is shown; a failure becomes Coil's error, so the placeholder shows. */
internal class ImageIoDecoder(private val result: SourceFetchResult, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult {
        val bytes = result.source.source().use { it.readByteArray() }
        val bitmap = decodeWithImageIo(bytes) { w, h -> maxPixelSize(w, h, options) }
            ?: error("ImageIO could not decode this page")
        return DecodeResult(bitmap.asImage(), isSampled = true)
    }

    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder =
            ImageIoDecoder(result, options)
    }
}

/** The longest side to decode a [width] x [height] image at for [options]' size, or null for full size. */
internal fun maxPixelSize(width: Int, height: Int, options: Options): Int? {
    val ratios = listOfNotNull(
        options.size.width.pxOrElse { -1 }.takeIf { it > 0 }?.let { it.toDouble() / width },
        options.size.height.pxOrElse { -1 }.takeIf { it > 0 }?.let { it.toDouble() / height },
    )
    if (ratios.isEmpty()) return null
    val scale = if (options.scale == Scale.FILL) ratios.max() else ratios.min()
    return if (scale >= 1.0) null else max(1, ceil(max(width, height) * scale).toInt())
}

/** [maxSide] gets the image's pixel size and returns the longest side wanted (null: full size). */
@OptIn(ExperimentalForeignApi::class)
internal fun decodeWithImageIo(bytes: ByteArray, maxSide: (width: Int, height: Int) -> Int?): Bitmap? {
    if (bytes.isEmpty()) return null
    val data = bytes.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.convert()) } ?: return null
    try {
        val source = CGImageSourceCreateWithData(data, null) ?: return null
        try {
            val props = CGImageSourceCopyPropertiesAtIndex(source, 0u, null) ?: return null
            val width = intOf(props, kCGImagePropertyPixelWidth)
            val height = intOf(props, kCGImagePropertyPixelHeight)
            CFRelease(props)
            if (width <= 0 || height <= 0) return null
            val options = CFDictionaryCreateMutable(null, 3, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
            CFDictionarySetValue(options, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
            CFDictionarySetValue(options, kCGImageSourceCreateThumbnailWithTransform, kCFBooleanTrue)
            val side = min(maxSide(width, height) ?: max(width, height), max(width, height))
            memScoped {
                val n = alloc<IntVar>().apply { value = side }
                val number = CFNumberCreate(null, kCFNumberIntType, n.ptr)
                CFDictionarySetValue(options, kCGImageSourceThumbnailMaxPixelSize, number)
                CFRelease(number)
            }
            val image = CGImageSourceCreateThumbnailAtIndex(source, 0u, options)
            CFRelease(options)
            image ?: return null
            try {
                val w = CGImageGetWidth(image).toInt()
                val h = CGImageGetHeight(image).toInt()
                val rowBytes = w * 4
                val pixels = ByteArray(rowBytes * h)
                val space = CGColorSpaceCreateDeviceRGB()
                val drawn = pixels.usePinned { pinned ->
                    val context = CGBitmapContextCreate(
                        pinned.addressOf(0), w.convert(), h.convert(), 8u, rowBytes.convert(), space,
                        CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value,
                    )
                    // No context (e.g. out of memory): fail into the placeholder, not a blank page.
                    context?.let {
                        CGContextDrawImage(it, CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble()), image)
                        CGContextRelease(it)
                    } != null
                }
                CGColorSpaceRelease(space)
                if (!drawn) return null
                return Bitmap().apply {
                    installPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL), pixels, rowBytes)
                    setImmutable()
                }
            } finally {
                CGImageRelease(image)
            }
        } finally {
            CFRelease(source)
        }
    } finally {
        CFRelease(data)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun intOf(dict: CFDictionaryRef, key: kotlinx.cinterop.CPointer<*>?): Int = memScoped {
    val number: CFNumberRef = CFDictionaryGetValue(dict, key)?.reinterpret() ?: return 0
    val out = alloc<IntVar>()
    if (CFNumberGetValue(number, kCFNumberIntType, out.ptr)) out.value else 0
}
