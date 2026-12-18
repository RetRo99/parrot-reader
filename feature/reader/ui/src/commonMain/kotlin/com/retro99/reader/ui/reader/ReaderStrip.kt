package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberColors
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberEinkColors
import com.retro99.base.ui.compose.EmberNightColors
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.reader.ui.model.renderedPageColor

/** The progress strip's text lines up with the page's own 24dp edge (QA-BUG-2294); ReaderStripWidthTest pins it in the overlay. */
internal val STRIP_SIDE_PADDING = 24.dp

/**
 * The clock the strip shows: wherever there is no system status bar to show it, that is on full screen and on the web
 * (a browser tab has none). Otherwise the status bar has the time and the strip does not say it twice (QA-BUG-2381).
 */
internal fun stripClock(currentTime: String, fullscreen: Boolean, web: Boolean): String = if (fullscreen || web) currentTime else ""

/** The chapter title the strip shows: not while the panel's scrubber and dock name the chapter already (QA-BUG-2381). */
internal fun stripChapterTitle(title: String, panelShown: Boolean): String = if (panelShown) "" else title

/**
 * The voice or audio line the strip shows: none when it is blank, or when the dock or mini player draws the same
 * words (QA-BUG-2291). Both strip sites in ReaderOverlay go through here, so a blank label never reaches the strip as "".
 */
internal fun stripAudioLabel(stripLabel: String?, playerLabel: String?): String? =
    stripLabel?.let(::stripAudioStatus)?.takeIf { it != playerLabel }

/** The strip's page line and time line. */
internal data class StripNumbers(val page: String, val time: String?)

/** While the reading panel is up its scrubber says the chapter page and the time left, so the strip says neither (QA-BUG-2451). */
internal fun stripNumbers(page: String, time: String?, panelShown: Boolean): StripNumbers =
    if (panelShown) StripNumbers("", null) else StripNumbers(page, time)

/** The window width from which the web's Contents and Search dock as a panel; under it they are bottom sheets (QA-BUG-2421). */
internal val PANELS_DOCK_FROM = 600.dp

internal fun panelsDock(windowWidth: androidx.compose.ui.unit.Dp): Boolean = windowWidth >= PANELS_DOCK_FROM

/** The top bar and the strip are the page's own colour, so no seam shows between them and the page; on e-ink they stay the e-ink surface (QA-BUG-2452). */
internal fun chromeSurface(page: Color, surface: Color, eink: Boolean): Color = if (eink) surface else page

/** [chromeSurface] for the reader's theme in the app as it is now (Night, Day or e-ink). */
@Composable
internal fun readerChromeSurface(theme: ReaderThemeUi): Color {
    val eink = Ember.style.isEink
    return chromeSurface(theme.renderedPageColor(appDark = Ember.colors.bg.luminance() < 0.5f, eink = eink), Ember.colors.surface, eink)
}

/** The inks drawn on the page-coloured top bar, and whether the status bar icons over the bar or the page are dark (light bar) or light. */
internal class ChromeInk(val colors: EmberColors, val darkStatusIcons: Boolean)

/** The bar's title, arrow and status icons follow the bar's own colour, never the app's theme (QA-BUG-2455). */
internal fun chromeInk(bar: Color, eink: Boolean): ChromeInk = when {
    eink -> ChromeInk(EmberEinkColors, darkStatusIcons = true)
    bar.luminance() < 0.5f -> ChromeInk(EmberNightColors, darkStatusIcons = false)
    else -> ChromeInk(EmberDayColors, darkStatusIcons = true)
}
