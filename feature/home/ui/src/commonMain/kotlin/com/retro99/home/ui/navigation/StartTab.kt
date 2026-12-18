package com.retro99.home.ui.navigation

/** Away from the app this long (in the background) and it starts on Home again. */
const val START_TAB_AWAY_MS = 12L * 60 * 60 * 1000

/**
 * The tab the app opens on: the last tab ([savedName], stored on this device only), but Home when
 * nothing is saved, the name is not a tab, or the app was in the background [START_TAB_AWAY_MS] or
 * more ([leftAtMillis] to [nowMillis]). No time away, or a clock that moved backwards, keeps the tab.
 */
fun startTabFor(savedName: String?, leftAtMillis: Long?, nowMillis: Long, openPhoneFiles: Boolean = false, afterSetup: Boolean = false, openLibrary: Boolean = false): HomeTab {
    if (openLibrary) return HomeTab.Library
    // "Go to my library" on the last setup step lands on the Library too (setup-r2).
    // "Open my library" (skip) at the end of setup lands on Home, where the tip cards are (QA-BUG-2661).
    if (afterSetup) return HomeTab.Home
    // The first-run Phone files picker is launched by the Library screen, so that tab must be the one shown (QA-BUG-1242).
    if (openPhoneFiles) return HomeTab.Library
    val saved = HomeTab.entries.firstOrNull { it.name == savedName } ?: return HomeTab.Home
    val away = leftAtMillis?.let { nowMillis - it } ?: return saved
    return if (away >= START_TAB_AWAY_MS) HomeTab.Home else saved
}

/**
 * The same rule when the app comes back to the front without a restart (ON_START): Home after [START_TAB_AWAY_MS] or
 * more away, else the tab it is on. A book open in the reader stays ([inReader]); no leave time or a clock that
 * moved backwards keeps the tab too.
 */
fun tabOnWarmResume(currentTab: HomeTab, inReader: Boolean, leftAtMillis: Long?, nowMillis: Long): HomeTab =
    if (inReader) currentTab else startTabFor(currentTab.name, leftAtMillis, nowMillis)
