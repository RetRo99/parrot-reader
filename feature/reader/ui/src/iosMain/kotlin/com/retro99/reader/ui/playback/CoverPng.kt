package com.retro99.reader.ui.playback

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.toBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage

/** The lock screen's artwork cap; Coil decodes the cover this small (NowPlayingInfo.swift has the same). */
internal const val COVER_MAX_SIDE_PX = 600

/**
 * A book cover as PNG for the lock screen, at most [COVER_MAX_SIDE_PX] on its longer side, through
 * the app's image loader: it already holds the library servers' sign-in.
 *
 * With [network] false no request is ever started: a server cover comes only from the loader's
 * disk cache, under [cacheKey] (the key the app's covers are cached by, the book's uuid), and a
 * local or edited cover from its own file or database; null when the app has not got it.
 */
suspend fun coverPngBytes(
    url: String,
    cacheKey: String? = null,
    network: Boolean = true,
    loader: ImageLoader = SingletonImageLoader.get(PlatformContext.INSTANCE),
): ByteArray? {
    val remote = url.startsWith("http://") || url.startsWith("https://")
    if (network || !remote) return decodePng(url, loader)
    // Read the cached bytes as a file: a request for the address could still reach the server.
    val snapshot = listOfNotNull(cacheKey, url).firstNotNullOfOrNull { key -> loader.diskCache?.openSnapshot(key) }
    return snapshot?.use { decodePng(it.data, loader) }
}

private suspend fun decodePng(data: Any, loader: ImageLoader): ByteArray? {
    val request = ImageRequest.Builder(PlatformContext.INSTANCE).data(data)
        .size(COVER_MAX_SIDE_PX)
        .precision(Precision.EXACT) // never larger than the cap
        .build()
    val image = loader.execute(request).image ?: return null
    return SkiaImage.makeFromBitmap(image.toBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
}
