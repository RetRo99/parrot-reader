package com.retro99.reader.domain.pen

/** Which strokes a touch of the eraser reaches. */
object StrokeEraser {
    /**
     * The strokes of [candidates] with a segment (or a lone dot) within [radius] of ([nx], [ny]);
     * the stroke's own half width counts too. [radius] is a fraction of the page width; [aspect]
     * is page height over width, so a distance down the page is measured in the same unit.
     */
    fun hit(candidates: List<PenStroke>, nx: Float, ny: Float, radius: Float, aspect: Float): List<PenStroke> =
        candidates.filter { reaches(it, nx, ny, radius, aspect) }

    private fun reaches(stroke: PenStroke, nx: Float, ny: Float, radius: Float, aspect: Float): Boolean {
        val n = stroke.pointCount
        if (n == 0) return false
        val reach = radius + stroke.width / 2
        val b = stroke.bounds
        if (nx < b.minX - reach || nx > b.maxX + reach || ny < b.minY - reach / aspect || ny > b.maxY + reach / aspect) {
            return false
        }
        val p = stroke.points
        val reachSq = reach * reach
        val tx = nx
        val ty = ny * aspect
        if (n == 1) return dist2(tx, ty, p[0], p[1] * aspect) <= reachSq
        for (i in 0 until n - 1) {
            if (segment2(tx, ty, p[2 * i], p[2 * i + 1] * aspect, p[2 * i + 2], p[2 * i + 3] * aspect) <= reachSq) return true
        }
        return false
    }

    private fun dist2(ax: Float, ay: Float, bx: Float, by: Float): Float = (ax - bx) * (ax - bx) + (ay - by) * (ay - by)

    /** Squared distance from point (px, py) to the segment (ax, ay)-(bx, by). */
    private fun segment2(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return dist2(px, py, ax, ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return dist2(px, py, ax + t * dx, ay + t * dy)
    }
}
