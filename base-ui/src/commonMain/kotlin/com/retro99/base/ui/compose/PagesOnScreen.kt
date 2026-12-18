package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min

/** The web reader's rule (reader-glue.mjs TWO_PAGES_FROM): a reader this wide shows two pages on Auto. */
val TWO_PAGES_FROM = 900.dp

/** A window whose shorter side is under this is a phone's, in any orientation: it shows one page. */
private val TABLET_SHORTER_SIDE = 600.dp

/**
 * Whether a phone or tablet offers the Pages on screen setting: a window from [TWO_PAGES_FROM]
 * wide on a tablet ([TABLET_SHORTER_SIDE]), so a large phone on its side stays one page. The web
 * always does, by its own rule.
 */
fun offersPagesOnScreen(window: DpSize): Boolean =
    window.width >= TWO_PAGES_FROM && min(window.width, window.height) >= TABLET_SHORTER_SIDE

/**
 * Pages of a reflowable book side by side on a phone or tablet: [asked] (Pages on screen, 1 or 2)
 * where the setting is offered, Auto (null) two there; one elsewhere whatever was asked,
 * since the setting syncs from wider screens and cannot be changed where it is not offered.
 */
fun reflowPagesOnScreen(asked: Int?, window: DpSize): Int =
    if (offersPagesOnScreen(window) && asked != 1) 2 else 1

/**
 * Pages of a fixed-layout book side by side: two on a tablet's window ([TABLET_SHORTER_SIDE]) held
 * sideways when the book's rendition:spread ([spread], null when it says nothing) is not "none",
 * unless Pages on screen [asked] for one where it is offered; a phone stays one page. The web's
 * port is fitSpread in reader-glue.mjs, which always offers the setting.
 */
fun fixedPagesOnScreen(asked: Int?, window: DpSize, spread: String?): Int =
    if (fitsTwoFixedPages(window, spread) && !(asked == 1 && offersPagesOnScreen(window))) 2 else 1

/** Whether two fixed pages (a comic's too) fit [window]: a tablet's, wider than tall, and a [spread] other than "none". */
fun fitsTwoFixedPages(window: DpSize, spread: String? = null): Boolean =
    window.width > window.height && window.height >= TABLET_SHORTER_SIDE &&
        !spread.orEmpty().trim().equals("none", ignoreCase = true)

/** The app window's size (a split screen's part, an unfolded foldable's inner screen). */
@Composable
fun windowSize(): DpSize = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { DpSize(it.width.toDp(), it.height.toDp()) } }
