package com.retro99.analytics.api

/**
 * The screens `screen_view` names: a bounded list, never a route's arguments. [screenClass] groups
 * them into areas of the app (Firebase's `screen_class`).
 */
enum class AppScreen(val value: String, val screenClass: String) {
    Splash("splash", "onboarding"),
    Welcome("welcome", "onboarding"),
    Login("login", "onboarding"),
    Home("home", "library"),
    BooksLibrary("books_library", "library"),
    BookDetail("book_detail", "library"),
    Series("series", "library"),
    SeriesDetail("series_detail", "library"),
    AuthorDetail("author_detail", "library"),
    Catalogue("catalogue", "library"),
    AddBooks("add_books", "library"),
    Search("search", "library"),
    Reader("reader", "reader"),
    ReaderSettings("reader_settings", "reader"),
    TtsVoiceSettings("tts_voice_settings", "reader"),
    Bookmarks("bookmarks", "reader"),
    SavedItems("saved_items", "reader"),
    You("you", "settings"),
    Statistics("statistics", "statistics"),
    StatisticsDetail("statistics_detail", "statistics"),
    AppSettings("app_settings", "settings"),
    ServerManagement("server_management", "settings"),
    SyncAndBackup("sync_and_backup", "settings"),
    CloudAccount("cloud_account", "settings"),
    Profiles("profiles", "settings"),
    Diagnostics("diagnostics", "settings"),
    Paywall("paywall", "billing"),
}

/** How the user got to a screen. */
enum class ScreenNavigationMethod(val value: String) {
    Launch("launch"),
    Tab("tab"),
    TabReselect("tab_reselect"),
    Back("back"),
    Open("open"),
    DeepLink("deep_link"),
    ;

    companion object {
        /**
         * Back when [current] is what [previous] was before its last pages were popped, else Open.
         * Null when there is no earlier stack to compare with.
         */
        fun between(previous: List<Any?>?, current: List<Any?>): ScreenNavigationMethod? = when {
            previous == null -> null
            current.size < previous.size && previous.subList(0, current.size) == current -> Back
            else -> Open
        }
    }
}

/** One screen shown. Firebase's own `screen_view`; PostHog records it as `$screen`. */
data class ScreenView(
    val screen: AppScreen,
    val previousScreen: AppScreen?,
    val method: ScreenNavigationMethod,
) : AnalyticsEvent {
    override val name: String = "screen_view"
    override val parameters: Map<String, Any> = buildMap {
        put("screen_name", screen.value)
        put("screen_class", screen.screenClass)
        previousScreen?.let { put("previous_screen", it.value) }
        put("navigation_method", method.value)
    }
}

/**
 * Sends one [ScreenView] per screen actually shown, whichever navigation layer shows it, and
 * remembers the screen before it. Call it from the main thread.
 *
 * Nothing is sent when nothing new is shown:
 * - a report of the page already shown (same key), even while an overlay is open over it, as
 *   when an Activity is recreated and every layer reports its page again;
 * - a report of another page with the same screen name as the one shown (the catalogue's steps,
 *   two settings pages), so `previous_screen` is never the screen itself. Tab reselect is the one
 *   deliberate repeat.
 */
class ScreenViewTracker(private val analytics: Analytics) {
    private var lastScreen: AppScreen? = null
    private var base: Pair<AppScreen, Any>? = null
    private var overlay: AppScreen? = null
    private var pending: Expectation? = null

    /**
     * The next page reported was reached this way (a deep link, a Back that leaves a layer). With
     * [key], only the report of that page takes it; without, the next report takes it, and a
     * report that sends nothing (the page already shown) drops it.
     */
    fun expect(method: ScreenNavigationMethod, key: Any? = null) {
        pending = Expectation(method, key)
    }

    /**
     * [screen] is now the visible page. [key] tells two pages of the same screen apart (two books'
     * details); [inferred] is what the caller could tell from its own back stack.
     */
    fun show(screen: AppScreen, key: Any = screen, inferred: ScreenNavigationMethod? = null) {
        val expected = pending?.takeIf { it.key == null || it.key == key }
        if (expected != null) pending = null
        if (key == base?.second) return
        base = screen to key
        overlay = null
        // A new page of the screen already shown is a step inside it, unless it was expected.
        if (screen == lastScreen && expected == null) return
        val method = expected?.method ?: inferred ?: if (lastScreen == null) {
            ScreenNavigationMethod.Launch
        } else {
            ScreenNavigationMethod.Open
        }
        send(screen, method)
    }

    /** A sheet or panel listed in [AppScreen] opened over the current page. */
    fun showOverlay(screen: AppScreen) {
        if (overlay == screen) return
        overlay = screen
        if (screen != lastScreen) send(screen, ScreenNavigationMethod.Open)
    }

    /** The open overlay closed: the page under it is shown again. */
    fun closeOverlay() {
        if (overlay == null) return
        overlay = null
        val (screen, _) = base ?: return
        if (screen != lastScreen) send(screen, ScreenNavigationMethod.Back)
    }

    /** The user tapped the tab they are already on: its page is reported again. */
    fun reselectTab() {
        val (screen, _) = base ?: return
        send(screen, ScreenNavigationMethod.TabReselect)
    }

    private fun send(screen: AppScreen, method: ScreenNavigationMethod) {
        analytics.logFeatureUsage(ScreenView(screen, lastScreen, method))
        lastScreen = screen
    }

    private class Expectation(val method: ScreenNavigationMethod, val key: Any?)
}
