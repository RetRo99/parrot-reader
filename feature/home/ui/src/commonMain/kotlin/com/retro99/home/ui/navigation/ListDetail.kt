package com.retro99.home.ui.navigation

/** A list and the page opened from it, shown side by side on a wide window. */
data class SidePanel(val list: HomeDestination, val page: HomeDestination)

/**
 * Which pages open beside their list on a wide window (A10, docs/redesign-a10-plan.md). The tab's
 * stack is the truth: the list is its first entry, the page its last, so Back pops the panel first.
 */
object ListDetail {
    /** The side panel a tab's [stack] shows, or null: one pane, or a page that stays full screen. */
    fun panel(stack: List<HomeDestination>, twoPane: Boolean, webPointer: Boolean = false): SidePanel? {
        if (!twoPane || stack.size < 2) return null
        val list = stack.first()
        val page = stack.last()
        val opensBeside = when (list) {
            HomeDestination.BooksList -> page is HomeDestination.BookDetail || page is HomeDestination.SeriesDetail
            // Wide web with a mouse draws Settings' own section list and pane (SettingsTwoPane).
            HomeDestination.You -> (page in youPages || page is HomeDestination.SettingsSectionPage) &&
                !(webPointer && page.settingsSection != null)
            else -> false
        }
        return if (opensBeside) SidePanel(list, page) else null
    }

    /** The key of You's row for Parrot Cloud (Sync & backup), Sources, Statistics and Settings. */
    const val YOU_ACCOUNT = "you:account"
    const val YOU_SOURCES = "you:sources"
    const val YOU_STATISTICS = "you:statistics"
    const val YOU_SETTINGS = "you:settings"

    /** The list row to draw selected while [page] is open beside its list: a book's uuid, or a You row key; null for none. */
    fun selection(page: HomeDestination?): String? = when {
        page is HomeDestination.BookDetail -> page.bookUuid
        page == HomeDestination.SyncAndBackup -> YOU_ACCOUNT
        page == HomeDestination.ServerManagement -> YOU_SOURCES
        page == HomeDestination.Statistics -> YOU_STATISTICS
        page != null && (page in youPages || page is HomeDestination.SettingsSectionPage) -> YOU_SETTINGS
        else -> null
    }

    private val youPages: Set<HomeDestination> = setOf(
        HomeDestination.Statistics, HomeDestination.AppSettings, HomeDestination.ServerManagement,
        HomeDestination.SyncAndBackup, HomeDestination.Diagnostics, HomeDestination.Readwise,
        HomeDestination.Hardcover, HomeDestination.KosyncSync, HomeDestination.CloudPreparedAudio,
        HomeDestination.RecapSettings,
    )
}
