package com.retro99.home.ui.navigation

/** How the web's address bar follows a change of the page shown. */
enum class SiteHistoryMove { Push, Replace }

/**
 * The browser history entry follows the app's stack: a page that took the place of the one open
 * (a book opened from the Add books page) replaces its entry, so browser Back skips the page it
 * replaced. Everything else (a new page, the app's own Back, another tab) adds an entry.
 */
fun siteHistoryMove(
    before: List<HomeDestination>,
    after: List<HomeDestination>,
    sameTab: Boolean,
): SiteHistoryMove =
    if (sameTab && before.size > 1 && before.size == after.size && before.dropLast(1) == after.dropLast(1) && before.last() != after.last()) {
        SiteHistoryMove.Replace
    } else {
        SiteHistoryMove.Push
    }
