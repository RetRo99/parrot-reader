package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Where the four places sit (redesign rule 1). */
enum class NavPlacement { BottomBar, Rail, SiteHeader }

/** What a window of a given width does: where the places are and whether a list opens its page beside it. */
data class WideLayout(val nav: NavPlacement, val twoPane: Boolean)

/**
 * The layout for a window [width] wide (A10, docs/redesign-a10-plan.md): bottom bar under 600 dp,
 * the rail from 600 dp, and from 840 dp two panes. [siteHeader]: web's header carries the places
 * from 840 dp instead of the rail. Height plays no part: short windows (a phone sideways) scroll.
 */
fun wideLayoutFor(width: Dp, siteHeader: Boolean = false): WideLayout = wideLayoutFor(widthClassFor(width), siteHeader)

/** [wideLayoutFor] for a window whose [WindowWidthClass] is already known (the app reads it from [LocalWindowWidthClass]). */
fun wideLayoutFor(widthClass: WindowWidthClass, siteHeader: Boolean = false): WideLayout {
    val nav = when {
        widthClass == WindowWidthClass.Compact -> NavPlacement.BottomBar
        widthClass == WindowWidthClass.Expanded && siteHeader -> NavPlacement.SiteHeader
        else -> NavPlacement.Rail
    }
    return WideLayout(nav, twoPane = hasTwoPanes(widthClass))
}

/** The layout of this window: the one rule the shell, the side panels and the forms follow. */
@Composable
fun currentWideLayout(siteHeader: Boolean = false): WideLayout = wideLayoutFor(LocalWindowWidthClass.current, siteHeader)

/** Two panes from the Expanded width class (840 dp). */
fun hasTwoPanes(widthClass: WindowWidthClass): Boolean = widthClass == WindowWidthClass.Expanded

/** Width of the list pane in two-pane layouts: about a third of the width the panes share, 320 to 420 dp. */
fun listPaneWidthFor(contentWidth: Dp): Dp = (contentWidth * 0.36f).coerceIn(320.dp, 420.dp)

/**
 * What the page pane of a side panel is showing, as the key the list pane's row carries (a book's
 * uuid in Library, a row key in You). A row whose key matches is drawn selected, in Ember (rule 4).
 * Null: no panel, nothing selected.
 */
val LocalListPaneSelection = staticCompositionLocalOf<String?> { null }

/** True inside the list pane of [ListDetailPanes]: the pane draws as a Compact window, but the real window is wide, so phone-upright chrome stays out. */
val LocalInListPane = staticCompositionLocalOf { false }

/** True while web's site header is on screen and holds the Library search and Add (QA-BUG-0831), whatever the last pointer was; the list pane then draws no copy. Provided by web's SiteFrame. */
val LocalListPaneChromeInFrame = staticCompositionLocalOf { false }

/** Widest a form's column gets: narrower than the 720 dp reading column, so a field is not a ruler. */
val formMaxWidth = 560.dp

/** Like [centredMaxWidth] with [formMaxWidth] on wide windows; Compact keeps today's full width. */
fun Modifier.formColumn(): Modifier = composed {
    if (LocalWindowWidthClass.current == WindowWidthClass.Compact) Modifier else Modifier.centredMaxWidth(formMaxWidth)
}
