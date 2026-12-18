package com.retro99.reader.ui.bridge

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberNightColors

/** The web reader page's colours, as CSS hex. In common code so the host tests can check them. */
internal data class WebPageColours(val background: String, val text: String, val link: String) {
    /** [background] as a colour, for what Compose draws around the page. */
    val page: Color get() = Color(0xFF000000 or background.removePrefix("#").toLong(16))
}

private fun Color.hex(): String = "#" + (toArgb() and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

// The book's links in Ember's accent text of the page's lightness, never the browser's blue
// (2.16:1 on the dark page); the phones leave Readium's own, so there is no reader link token.
private val LIGHT_PAGE = WebPageColours("#FFFFFF", "#1A1A1A", EmberDayColors.accentText.hex())
private val SEPIA_PAGE = WebPageColours("#F4ECD8", "#3B2F20", EmberDayColors.accentText.hex())
private val DARK_PAGE = WebPageColours("#17120E", "#E8DFD0", EmberNightColors.accentText.hex())

// "Match app" (SYSTEM) follows the app: Night gives the dark page, Day and E-ink the light one,
// as on the phones (ReaderThemeUi.resolved).
internal fun webPageColours(theme: String, appIsDark: Boolean): WebPageColours = when (theme) {
    "LIGHT" -> LIGHT_PAGE
    "SEPIA" -> SEPIA_PAGE
    "DARK" -> DARK_PAGE
    else -> if (appIsDark) DARK_PAGE else LIGHT_PAGE
}
