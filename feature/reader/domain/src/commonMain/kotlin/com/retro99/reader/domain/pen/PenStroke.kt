package com.retro99.reader.domain.pen

/**
 * One pen stroke on a PDF page. [page] is 1-based. [points] is x,y pairs, page-normalised: 0..1 of
 * the displayed page, so the stroke stays on the same spot of the page at any zoom, window size or
 * rotation. [width] is a fraction of the page width. [color] is ARGB.
 */
class PenStroke(
    val id: String,
    val page: Int,
    val color: Long,
    val width: Float,
    val points: FloatArray,
    val createdAt: Long,
    /** Ink of an account that is not the one signed in: it stays on this phone and never uploads (remote revision -1). */
    localOnly: Boolean = false,
) {
    var localOnly: Boolean = localOnly
        internal set

    val pointCount: Int get() = points.size / 2

    /** The box around the points, widened by nothing; for a quick reject before a segment test. */
    val bounds: StrokeBounds by lazy {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until pointCount) {
            val x = points[2 * i]
            val y = points[2 * i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        StrokeBounds(minX, minY, maxX, maxY)
    }

    override fun equals(other: Any?): Boolean = other is PenStroke &&
        id == other.id && page == other.page && color == other.color && width == other.width &&
        createdAt == other.createdAt && points.contentEquals(other.points)

    override fun hashCode(): Int = 31 * id.hashCode() + points.contentHashCode()
}

class StrokeBounds(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

/** The pen sizes, as a fraction of the page width (a phone page is about 360dp wide). */
enum class PenWidth(val fraction: Float) {
    Thin(0.0025f),
    Medium(0.005f),
    Thick(0.011f),
}
