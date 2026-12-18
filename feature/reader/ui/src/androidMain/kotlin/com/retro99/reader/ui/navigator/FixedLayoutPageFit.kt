package com.retro99.reader.ui.navigator

import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.LinearLayout
import androidx.core.view.descendants
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager

/**
 * Fits each fixed-layout page inside the reader. Readium Kotlin 3.4 shows a fixed-layout page, or a
 * spread, in a row of WebViews as wide as the reader whose height follows the page, centred, so a
 * page taller than the reader at that width (any page sideways, a spread on a tablet) is cut off at
 * the top and bottom and cannot be scrolled (readium/kotlin-toolkit#666, not planned for that
 * navigator). The row is drawn smaller and centred until the whole page shows. Its size is left
 * alone: a loaded WebView does not rescale its page when it is made narrower. Register it on the
 * EpubNavigatorFragment's childFragmentManager for a fixed-layout book only: Readium's page
 * fragment and views are internal, so a page is known by its row of WebViews (a LinearLayout).
 */
internal object FixedLayoutPageFit : FragmentManager.FragmentLifecycleCallbacks() {
    override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
        if (v !is ViewGroup) return
        val row = v.descendants.firstOrNull { it is WebView }?.parent as? LinearLayout ?: return
        val fit = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (row.width == 0 || row.height == 0) return@OnLayoutChangeListener
            val box = Rect(0, 0, row.width, row.height)
            v.offsetDescendantRectToMyCoords(row, box) // where Readium put it, before any scaling
            val scale = fixedLayoutPageScale(v.width, v.height, box.width(), box.height())
            row.pivotX = row.width / 2f
            row.pivotY = row.height / 2f
            row.scaleX = scale
            row.scaleY = scale
            row.translationX = v.width / 2f - box.exactCenterX()
            row.translationY = v.height / 2f - box.exactCenterY()
        }
        v.addOnLayoutChangeListener(fit)
        row.addOnLayoutChangeListener(fit)
    }
}

/** How much smaller a page row of [rowWidth] x [rowHeight] is drawn to fit the area whole; never larger. */
internal fun fixedLayoutPageScale(areaWidth: Int, areaHeight: Int, rowWidth: Int, rowHeight: Int): Float =
    minOf(1f, areaWidth.toFloat() / rowWidth, areaHeight.toFloat() / rowHeight)
