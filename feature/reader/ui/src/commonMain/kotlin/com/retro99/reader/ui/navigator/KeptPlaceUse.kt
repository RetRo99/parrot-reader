package com.retro99.reader.ui.navigator

/**
 * QA-BUG-1194 / QA-BUG-1207: the place kept from an earlier run is used by the first plain Play after a reopen only.
 * Any other start (a sentence tap that starts, a chapter start) lets it go, so a later Stop then Play starts on the page shown.
 */
internal class KeptPlaceUse {
    private var used = false

    /** A deliberate start was requested. */
    fun deliberateStart() {
        used = true
    }

    /** The kept place a plain Play may use, once and never after a deliberate start; it is let go by [deliberateStart] once the start began. */
    fun <T : Any> take(kept: T?): T? = kept.takeUnless { used }

    private var armed = false

    /** A start was requested; the kept place goes only when the engine says speech began. */
    fun armStart() {
        armed = true
    }

    /** The engine reported that speech began: lets the kept place go once, if a start is armed. */
    fun speechStarted() {
        if (armed) deliberateStart()
        armed = false
    }

    /** A Stop: a start that has not begun yet keeps the kept place. */
    fun stopped() {
        armed = false
    }
}
