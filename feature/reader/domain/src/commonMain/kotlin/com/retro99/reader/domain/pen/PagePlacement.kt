package com.retro99.reader.domain.pen

/**
 * Where one page sits on the screen right now, in view pixels: its top-left corner and size at the
 * current zoom. Normalising a touch against it, and drawing a stored point back through it, is
 * what keeps ink on the page when the page is scrolled, zoomed or the window changes size.
 */
class PagePlacement(val left: Float, val top: Float, val width: Float, val height: Float) {
    /** 0..1 across the page; a touch just outside the page is held on its edge. */
    fun normX(x: Float): Float = if (width <= 0f) 0f else ((x - left) / width).coerceIn(0f, 1f)

    fun normY(y: Float): Float = if (height <= 0f) 0f else ((y - top) / height).coerceIn(0f, 1f)

    fun screenX(nx: Float): Float = left + nx * width

    fun screenY(ny: Float): Float = top + ny * height

    /** A width in view pixels as a fraction of the page width. */
    fun normWidth(px: Float): Float = if (width <= 0f) 0f else px / width

    fun pxWidth(fraction: Float): Float = fraction * width

    /** Page height over width: the y axis is this much longer than the x axis in page-width units. */
    val aspect: Float get() = if (width <= 0f) 1f else height / width

    fun contains(x: Float, y: Float): Boolean = x >= left && x <= left + width && y >= top && y <= top + height
}
