package com.retro99.base

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** Longest side a stored cover keeps: the largest cover the app shows (tablet details) stays sharp. */
const val COVER_MAX_SIDE_PX = 2048

/** The power-of-two [BitmapFactory.Options.inSampleSize] that brings the long side to at most [maxSide]. */
fun coverSampleSize(width: Int, height: Int, maxSide: Int = COVER_MAX_SIDE_PX): Int {
    var sample = 1
    while (maxOf(width, height) / sample > maxSide) sample *= 2
    return sample
}

/** Decodes cover [bytes] downsampled, so a huge picture (8000x8000) never decodes whole. */
fun decodeCoverBitmap(bytes: ByteArray, maxSide: Int = COVER_MAX_SIDE_PX): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply { inSampleSize = coverSampleSize(bounds.outWidth, bounds.outHeight, maxSide) }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

fun Bitmap.toPngBytes(): ByteArray = ByteArrayOutputStream().use { out ->
    compress(Bitmap.CompressFormat.PNG, 100, out)
    out.toByteArray()
}
