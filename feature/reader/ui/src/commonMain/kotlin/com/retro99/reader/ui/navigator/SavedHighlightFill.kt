package com.retro99.reader.ui.navigator

import com.retro99.base.ui.compose.argbToCss

/**
 * A saved-item fill box as the phones' Readium draws it (Android's SavedHighlightStyle, the
 * iPhone's saved-highlight template): blended onto the page, multiply on a light page and
 * screen on a dark one ([darkPage]), so a book's own body background cannot hide it.
 */
object SavedHighlightFill {
    const val STYLESHEET = ".parrot-saved-highlight { z-index: 0; border-radius: 3px; box-sizing: border-box; }"

    /** One fill box, in markup the navigator can position: [tint] keeps its own alpha. */
    fun element(tint: Int, darkPage: Boolean): String {
        val blend = if (darkPage) "screen" else "multiply"
        return """<div class="parrot-saved-highlight" style="background-color: ${tint.argbToCss()} !important; mix-blend-mode: $blend;"/>"""
    }
}
