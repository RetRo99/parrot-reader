package com.retro99.reader.ui.tts

/**
 * "iPhone" or "iPad" where the D2 iPhone wording applies (the `_ios` strings take it as
 * `%1$s`); null on Android and the web, which keep Android's wording.
 */
expect fun preparationDeviceName(): String?
