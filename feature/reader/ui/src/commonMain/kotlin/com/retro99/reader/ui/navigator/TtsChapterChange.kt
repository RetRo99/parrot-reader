package com.retro99.reader.ui.navigator

/**
 * The locator collector's stop/clear/reload decision, independent of Android. While a
 * chapter is being read, or paused on a sentence, nothing reloads: a page turned by hand into another chapter leaves
 * the voice in its own (RA-13), and Play takes the page back to it (QA-BUG-0724). Only a voice that holds nothing
 * (a stop) reloads: Play reads the chapter shown (RA-40). An off-page start owns its
 * sentences before it has any current sentence.
 */
internal fun shouldReloadTtsChapter(
    previousHref: String?,
    newHref: String,
    narratedHref: String?,
    pendingOffPageHref: String? = null,
): Boolean = previousHref != null && previousHref != newHref && narratedHref == null && pendingOffPageHref == null
