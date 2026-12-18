package com.retro99.reader.ui.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import androidx.media3.common.MediaMetadata
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.retro99.base.CoverOverrideUrl
import com.retro99.base.decodeCoverBitmap
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

internal const val MAX_EMBEDDED_ARTWORK_BYTES = 256 * 1024

/** Long side of the small cover copy media metadata carries; the largest media widget shows less. */
internal const val MEDIA_ARTWORK_MAX_SIDE_PX = 512

/** The notification's and Android Auto's lines for [NowPlayingLabels]. */
internal fun NowPlayingLabels.metadataBuilder(): MediaMetadata.Builder = MediaMetadata.Builder()
    .setTitle(title)
    .setDisplayTitle(title)
    .setArtist(artist)
    .setAlbumTitle(album)

internal fun MediaMetadata.Builder.setArtworkDataIfSmall(
    artwork: ByteArray?,
    logTag: String,
): MediaMetadata.Builder {
    if (artwork == null) return this
    if (artwork.size > MAX_EMBEDDED_ARTWORK_BYTES) {
        Log.w(
            logTag,
            "Skipping embedded artwork (${artwork.size} bytes); Media3 clones metadata " +
                "for controller updates and large artwork can OOM low-memory devices.",
        )
        return this
    }
    return setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
}

internal const val MAX_DOWNLOADED_COVER_BYTES = 16 * 1024 * 1024L
private const val MEDIA_ARTWORK_TIMEOUT_MS = 10_000L

/**
 * [coverUrl] as artwork small enough for media metadata, through the app's image loader: it
 * holds the library servers' sign-in (by origin) and reads edited `parrot-cover:` covers.
 * `file://` is read only inside the app's own cover storage: a server's coverUrl must not hand a
 * local image to connected controllers. Null when there is no cover, it cannot be loaded within
 * 10 s, it is over [MAX_DOWNLOADED_COVER_BYTES], or the scheme is not allowed.
 */
internal suspend fun loadMediaArtwork(context: Context, coverUrl: String?, logTag: String): ByteArray? {
    val data: Any = mediaArtworkSource(context, coverUrl) ?: return null
    val request = ImageRequest.Builder(context).data(data)
        // Imports replace their cover at the same path. A path-keyed bitmap can belong to the previous image.
        .apply { if (data is File) memoryCachePolicy(CachePolicy.DISABLED) }
        .size(MEDIA_ARTWORK_MAX_SIDE_PX)
        .allowHardware(false) // drawn on a software canvas to make the JPEG
        .decoderFactory(CappedBitmapDecoderFactory(MAX_DOWNLOADED_COVER_BYTES))
        .build()
    val image = withTimeoutOrNull(MEDIA_ARTWORK_TIMEOUT_MS) { SingletonImageLoader.get(context).execute(request).image }
    return image?.toBitmap()?.toMediaArtwork(logTag)
}

/** What the image loader may read for [coverUrl]: a cover-storage File, parrot-cover:, http(s); else null. */
internal fun mediaArtworkSource(context: Context, coverUrl: String?): Any? {
    if (coverUrl == null) return null
    if (CoverOverrideUrl.isOverride(coverUrl)) return coverUrl
    val scheme = coverUrl.substringBefore(':', "").lowercase()
    if (scheme == "http" || scheme == "https") return coverUrl
    if (scheme != "file") return null
    // Same folder as AndroidBookFileTransferFileStore.coversDirectory. The File, not the URL, goes to
    // the loader, so no later percent-decoding can step outside it.
    val covers = File(context.filesDir, "imported_covers").canonicalFile
    val file = File(coverUrl.removePrefix("file://").removePrefix("file:")).canonicalFile
    return file.takeIf { it.path.startsWith(covers.path + File.separator) }
}

/** The bitmap decoder, refusing a source over [limit] bytes before it decodes anything. */
private class CappedBitmapDecoderFactory(private val limit: Long) : Decoder.Factory {
    private val bitmaps = BitmapFactoryDecoder.Factory()

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        if (result.source.source().request(limit + 1)) {
            return object : Decoder {
                override suspend fun decode(): DecodeResult = throw IOException("Cover over $limit bytes")
            }
        }
        return bitmaps.create(result, options, imageLoader)
    }
}

/**
 * A cover small enough for media metadata (RA-38): kept as it is when it fits under
 * [MAX_EMBEDDED_ARTWORK_BYTES], else a JPEG copy with the long side at most
 * [MEDIA_ARTWORK_MAX_SIDE_PX]. Null when it cannot be decoded. Decodes: call it off the main thread.
 */
internal fun mediaArtwork(cover: ByteArray?, logTag: String): ByteArray? {
    if (cover == null || cover.size <= MAX_EMBEDDED_ARTWORK_BYTES) return cover
    val bitmap = try {
        decodeCoverBitmap(cover, maxSide = MEDIA_ARTWORK_MAX_SIDE_PX * 2)
    } catch (e: Exception) {
        null
    }
    if (bitmap == null) {
        Log.w(logTag, "Cover artwork (${cover.size} bytes) could not be decoded; no artwork")
        return null
    }
    return try {
        bitmap.toMediaArtwork(logTag)
    } finally {
        bitmap.recycle()
    }
}

/** [mediaArtwork] for a cover already decoded. */
internal fun Bitmap.toMediaArtwork(logTag: String): ByteArray? {
    val scale = minOf(1f, MEDIA_ARTWORK_MAX_SIDE_PX.toFloat() / maxOf(width, height))
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    // JPEG has no transparency: a transparent cover goes on white, not black.
    // The receiver stays the caller's (it can be the image loader's cached bitmap); only our copies are recycled.
    val scaled = Bitmap.createScaledBitmap(this, w, h, true)
    val opaque = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    try {
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(scaled, 0f, 0f, null)
        }
        var quality = 85
        while (true) {
            val bytes = ByteArrayOutputStream().use { out ->
                opaque.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.toByteArray()
            }
            if (bytes.size <= MAX_EMBEDDED_ARTWORK_BYTES) return bytes
            if (quality <= 25) {
                Log.w(logTag, "Cover artwork still ${bytes.size} bytes at ${w}x$h; no artwork")
                return null
            }
            quality -= 15
        }
    } finally {
        if (scaled !== this) scaled.recycle()
        opaque.recycle()
    }
}
