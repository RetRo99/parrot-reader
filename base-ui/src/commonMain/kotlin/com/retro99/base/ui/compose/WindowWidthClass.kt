package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * How wide the app's window is (docs/wide-layout-plan.txt 1a). Compact is today's phone
 * layout; wide changes are written as "if Compact: today's code, else: the wide version".
 */
enum class WindowWidthClass { Compact, Medium, Expanded }

/** Material's breakpoints: Compact under 600 dp, Medium to 839 dp, Expanded from 840 dp. */
fun widthClassFor(width: Dp): WindowWidthClass = when {
    width < 600.dp -> WindowWidthClass.Compact
    width < 840.dp -> WindowWidthClass.Medium
    else -> WindowWidthClass.Expanded
}

/** Compact unless [ProvideWindowWidthClass] measured otherwise, so previews take today's path. */
val LocalWindowWidthClass = staticCompositionLocalOf { WindowWidthClass.Compact }

/**
 * Wide web with a mouse (design/WEB_WIDE_LAYOUTS_DESIGN.md): the web build, a window from 600 dp
 * and a mouse as the last pointer. Sheets become menus, popovers and dialogs, Settings gets two
 * panes and the library a filter column. Only web's SiteFrame provides true, so phones, tablets,
 * iPhone, touch on the web and screenshot tests keep today's layouts.
 */
val LocalWebPointerLayout = staticCompositionLocalOf { false }

/** From this window width the wide web library shows its filter column (under it, a popover). */
val WEB_FILTER_COLUMN_MIN = 1024.dp

/** Reading-column width: settings, details, forms, lists of rows. */
val contentMaxWidth = 720.dp

/** Wide-content width: the library grid and statistics. */
val wideContentMaxWidth = 1200.dp

/**
 * Where [centredMaxWidth] puts a column narrower than its space: centred, or at the start
 * inside web's site column (web/app SiteFrame.kt), so every page lines up with the header.
 */
val LocalColumnAlignment = staticCompositionLocalOf<Alignment.Horizontal> { Alignment.CenterHorizontally }

/**
 * Web's site column (web/app SiteFrame.kt): [widthPx] wide and centred in the window. Pages there
 * span the window, so the wheel and the scrollbar work from its edges, and content narrower than
 * the column sits at the column's start, lined up with the header, or in its middle when [centred]
 * ([CentredPage]); wider content is centred.
 */
data class SiteColumnAlignment(val widthPx: Int, val centred: Boolean = false) : Alignment.Horizontal {
    override fun align(size: Int, space: Int, layoutDirection: LayoutDirection): Int {
        val start = (space - maxOf(size, if (centred) 0 else minOf(space, widthPx))) / 2
        return if (layoutDirection == LayoutDirection.Ltr) start else space - start - size
    }
}

/**
 * A page whose narrow column ([centredMaxWidth], [columnPadding]) centres on web's site column while
 * its title bar ([siteColumn]) stays at the column's start: forms and short lists (owner, 2026-11-03,
 * Connect Dropbox). Elsewhere narrow columns are centred anyway.
 */
@Composable
fun CentredPage(content: @Composable () -> Unit) {
    val site = LocalColumnAlignment.current as? SiteColumnAlignment ?: return content()
    CompositionLocalProvider(LocalColumnAlignment provides site.copy(centred = true), content = content)
}

/** Keeps a full-width bar's content (a top bar's row) on web's site column; elsewhere it does nothing. */
fun Modifier.siteColumn(): Modifier = composed {
    val site = LocalColumnAlignment.current as? SiteColumnAlignment ?: return@composed Modifier
    Modifier.layout { measurable, constraints ->
        val inner = if (constraints.hasBoundedWidth) minOf(constraints.maxWidth, site.widthPx) else null
        val placeable = measurable.measure(if (inner == null) constraints else constraints.copy(minWidth = inner, maxWidth = inner))
        val width = if (inner == null) placeable.width else constraints.maxWidth
        layout(width, placeable.height) { placeable.place((width - placeable.width) / 2, 0) }
    }
}

/**
 * Fills the width up to [width], centred in what is left ([LocalColumnAlignment]). The alignment
 * gets the content's width and the whole space (wrapContentWidth passes only what is left), so
 * web's site column (SiteFrame.kt) can place it on the column inside a page as wide as the window.
 */
fun Modifier.centredMaxWidth(width: Dp): Modifier = composed {
    val alignment = LocalColumnAlignment.current
    layout { measurable, constraints ->
        val space = if (constraints.hasBoundedWidth) constraints.maxWidth else maxOf(width.roundToPx(), constraints.minWidth)
        val inner = minOf(space, width.roundToPx())
        val placeable = measurable.measure(constraints.copy(minWidth = inner, maxWidth = inner))
        layout(space, placeable.height) { placeable.place(alignment.align(placeable.width, space, layoutDirection), 0) }
    }
}

/**
 * Where a column [width] wide at most starts in [space], as [centredMaxWidth] puts it: on web's site
 * column, centred elsewhere. For lazy lists, which stay as wide as the page (so they scroll from its
 * edges) and reach their column through content padding.
 */
@Composable
fun columnStart(space: Dp, width: Dp): Dp = with(LocalDensity.current) {
    val inner = minOf(space, width).roundToPx()
    LocalColumnAlignment.current.align(inner, space.roundToPx(), LayoutDirection.Ltr).toDp()
}

/** Content padding that puts a page-wide lazy list's rows, [width] at most, on the page's column ([columnStart]). */
@Composable
fun BoxWithConstraintsScope.columnPadding(width: Dp, horizontal: Dp = 0.dp, vertical: Dp = 0.dp): PaddingValues {
    val lead = columnStart(maxWidth, width)
    val spare = maxWidth - minOf(maxWidth, width)
    return PaddingValues(start = horizontal + lead, end = horizontal + spare - lead, top = vertical, bottom = vertical)
}

/**
 * Measures the space it is given and provides its [WindowWidthClass] to [content]. Put at the
 * root of the window. Lays out exactly like a Box that passes its minimum size on.
 */
@Composable
fun ProvideWindowWidthClass(content: @Composable () -> Unit) {
    BoxWithConstraints(propagateMinConstraints = true) {
        CompositionLocalProvider(LocalWindowWidthClass provides widthClassFor(maxWidth)) {
            content()
        }
    }
}
