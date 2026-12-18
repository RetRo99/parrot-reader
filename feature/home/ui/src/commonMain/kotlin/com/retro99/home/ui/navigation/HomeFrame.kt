package com.retro99.home.ui.navigation

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.retro99.reader.ui.playback.NowPlayingInfo

/**
 * A platform's own frame around the home tabs: on web a site header and footer (web/app
 * SiteFrame.kt). Android and iOS set none, which keeps today's rail and bottom bar exactly.
 */
interface HomeFrame {
    /** Whether the frame shows the tabs, search and player itself: the rail and mini player then stay hidden. */
    @Composable
    fun showsTabs(): Boolean

    /** Draws [body] (the tabs' shell, always in the same place in the tree) inside the frame. */
    @Composable
    fun Frame(state: HomeFrameState, body: @Composable () -> Unit)

    /** The library's search text while the frame holds the search field; null keeps the library's own. */
    @Composable
    fun librarySearch(temporary: Boolean = false): String?

    /** The library changed its search text itself (cleared it, picked a recent search). */
    fun onLibrarySearchChanged(text: String, temporary: Boolean = false)

    /** A request for the library's "Add" file dialog, made in the frame; consumed like a phone-files request. */
    val addBooksRequest: Long?
    fun onAddBooksRequestConsumed(id: Long)

    /** Extra buttons in a book page's top bar (web: Copy link). */
    @Composable
    fun BookPageActions(serverId: String, bookUuid: String)

    /** Opens the frame's keyboard shortcuts list (web); null where there is none. Settings > Help offers it. */
    val showShortcuts: (() -> Unit)? get() = null

    /** Opens the browser's install dialog while it offers one (web); null otherwise. Settings > Help offers it. */
    @Composable
    fun installApp(): (() -> Unit)? = null

    /** Whether the browser keeps this site's data (web); null off the web. Settings > Library & sync says so. */
    @Composable
    fun browserStorage(): BrowserStorage? = null
}

/** The web's books, progress and notes live in the browser's storage for this site. */
enum class BrowserStorage {
    /** Not answered yet, or the browser cannot say. */
    Unknown,
    /** The browser agreed to keep it (navigator.storage.persist()). */
    Persistent,
    /** The browser said no: it may clear the site's data when space runs low. */
    MayBeCleared,
}

/** What [HomeFrame.Frame] is given: the tabs' state and what the shell would otherwise show. */
class HomeFrameState(
    val navigation: HomeNavigationStateHolder,
    val showBottomBar: Boolean,
    val onTabSelected: (HomeTab) -> Unit,
    val navigate: (HomeDestination) -> Unit,
    /** Shown only off the reader, as the shared mini player is. */
    val nowPlaying: NowPlayingInfo?,
    val isPlaying: Boolean,
    val onPlayPause: () -> Unit,
    val onOpenNowPlaying: () -> Unit,
    /** The add-a-server flow, as Settings › Library & sync › Add a server (web header: Add books › From a server). */
    val onAddServer: () -> Unit,
    val currentlyReading: CurrentlyReadingUiModel?,
    val onContinueReading: () -> Unit,
    val firstBookLibrary: Boolean = false,
    val nowPlayingFocus: FocusRequester? = null,
    val activeTabFocus: FocusRequester? = null,
    val isMiniPlayerExpanded: () -> Boolean = { false },
    /** Runs a page-changing action once, after the open page's question if it asks one (LeaveGuard); the first argument runs on Keep editing. [navigate], [onTabSelected], [onAddServer] and [onContinueReading] already pass through it. */
    val guarded: (onKeep: () -> Unit, action: () -> Unit) -> Unit = { _, action -> action() },
)

val LocalHomeFrame = staticCompositionLocalOf<HomeFrame?> { null }
