@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import com.retro99.books.ui.list.LocalShelfViews
import com.retro99.parrot.web.library.WebShelfViews
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.formatClockTime
import com.retro99.base.formatPlaybackRate
import com.retro99.base.ui.compose.CoilImage
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberAnchoredMenu
import com.retro99.base.ui.compose.EmberMenuItem
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.ParrotWebsite
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.LocalListPaneChromeInFrame
import com.retro99.base.ui.compose.currentWideLayout
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.SiteColumnAlignment
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.reader.domain.usecase.ObserveAllBooksWithProgressUseCase
import com.retro99.home.ui.appsettings.isSettingsTwoPane
import com.retro99.home.ui.navigation.BrowserStorage
import com.retro99.home.ui.navigation.HomeDestination
import com.retro99.home.ui.navigation.HomeFrame
import com.retro99.home.ui.navigation.HomeFrameState
import com.retro99.home.ui.navigation.HomeNavigationStateHolder
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.base.ui.compose.siteLink
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.translations.StringRes
import com.github.michaelbull.result.getOrElse
import com.retro99.parrot.HEADER_ACCOUNT_SIGNED_IN
import com.retro99.parrot.HEADER_GAP
import com.retro99.parrot.HEADER_ICON_GAP
import com.retro99.parrot.HEADER_SEARCH_ICON
import com.retro99.parrot.HeaderSearch
import com.retro99.parrot.SearchOverlay
import com.retro99.parrot.SlashAction
import com.retro99.parrot.headerPlayerParts
import com.retro99.parrot.headerRightWidths
import com.retro99.parrot.slashAction
import com.retro99.parrot.showsHeaderAdd
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.stringResource
import resources.translations.web_install_button
import resources.translations.app_settings_servers
import resources.translations.web_player_back
import resources.translations.web_player_forward
import resources.translations.mini_player_listening_controls
import resources.translations.web_player_pause
import resources.translations.web_player_play
import resources.translations.web_site_account
import resources.translations.web_site_account_signed_in
import resources.translations.web_site_account_signed_out
import resources.translations.web_site_sign_in
import resources.translations.web_site_signed_in_as
import resources.translations.web_site_add_books
import resources.translations.books_add_dropbox
import resources.translations.books_add_paste
import resources.translations.web_site_android_app
import resources.translations.web_site_cloud
import resources.translations.parrot_cloud_syncing
import resources.translations.web_site_cloud_row_synced
import resources.translations.web_site_cloud_row_offline
import resources.translations.web_site_cloud_row_problem
import resources.translations.web_site_copy_link
import resources.translations.web_site_help
import resources.translations.web_site_home
import resources.translations.web_site_link_copied
import resources.translations.web_site_privacy
import resources.translations.web_site_search
import resources.translations.web_site_terms
import resources.translations.web_site_version
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds
import com.retro99.base.ui.compose.clipFill
import com.retro99.cloudaccount.domain.model.accountInitial
import com.retro99.cloudaccount.domain.model.signedInEmail
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.usecase.ObserveCloudAuthStateUseCase
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncStatus

// The page's side is shell.js and media-session.mjs.
private fun jsKeys(handler: (String, Boolean, Boolean, Boolean) -> Boolean): Unit = js("globalThis.parrotShell.keys(handler)")
private fun jsKeysOff(): Unit = js("globalThis.parrotShell.keys(null)")
private fun jsCopy(text: String, done: String): Unit = js("globalThis.parrotShell.copyText(text, done)")
private fun jsOpen(address: String): Unit = js("globalThis.parrotShell.openLink(address)")
private fun jsVersion(): String = js("String(globalThis.parrotVersion?.name ?? '')")
private fun jsMediaNow(): String = js("JSON.stringify(globalThis.parrotMedia?.now?.() ?? null)")
private fun jsNarrationSkip(forward: Boolean): Unit = js("globalThis.parrotNarration?.skip(forward)")
private fun jsOnMenuTab(close: (() -> Unit)?): Unit = js("globalThis.parrotMenuTab = close")
// 1 granted, 0 refused, -1 the browser has no navigator.storage.persist.
private fun jsPersistStorage(done: (Int) -> Unit): Unit = js(
    "navigator.storage?.persist ? navigator.storage.persist().then((kept) => done(kept ? 1 : 0), () => done(0)) : done(-1)",
)

private const val ANDROID_APP_ADDRESS = "https://parrot.lunariastudios.dev/"

/** The site's column: header, pages and footer line up on it (1200 at 1440 wide, as drawn). */
private val COLUMN = 1200.dp
/** The pages' own side padding (BooksListScreen and the others), so their content lines up with the header. */
private val PAGE_PADDING = 24.dp
private val pill = RoundedCornerShape(50)

/**
 * Web's site around the home tabs on wide windows (design/screens/web-ideas-2026-10-15, R1, 05
 * and 06): a header with the sections, the library search, Add books, the account menu or, while
 * a book is narrated, the player; a footer; every page on one column; page addresses
 * (SiteAddress.kt) at every width; the command bar (CommandBar.kt) and the site's keys. Narrow
 * windows keep the app's own bottom bar and mini player.
 */
class SiteFrame(
    private val books: ObserveAllBooksWithProgressUseCase,
    private val preferences: Preferences,
    private val cloudAuth: ObserveCloudAuthStateUseCase,
    private val sync: SyncRepository,
) : HomeFrame {
    private val ordinarySearch = TextFieldState()
    private var temporarySearch = TextFieldState()
    private fun search(temporary: Boolean) = if (temporary) temporarySearch else ordinarySearch
    private var addRequest by mutableStateOf<Long?>(null)
    private var requests = 0L
    private var shortcuts by mutableStateOf(false)
    private var storage by mutableStateOf(BrowserStorage.Unknown)

    init {
        // Books, progress and notes live only in this site's storage: ask the browser once to keep it.
        jsPersistStorage { answer ->
            storage = when (answer) {
                1 -> BrowserStorage.Persistent
                0 -> BrowserStorage.MayBeCleared
                else -> BrowserStorage.Unknown
            }
        }
    }

    override val showShortcuts: () -> Unit = { shortcuts = true }

    @Composable
    override fun installApp(): (() -> Unit)? = rememberInstallApp()

    @Composable
    override fun browserStorage(): BrowserStorage = storage

    override val addBooksRequest: Long? get() = addRequest
    override fun onAddBooksRequestConsumed(id: Long) {
        if (addRequest == id) addRequest = null
    }

    @Composable
    override fun showsTabs(): Boolean = LocalWindowWidthClass.current == WindowWidthClass.Expanded

    @Composable
    override fun librarySearch(temporary: Boolean): String? = if (showsTabs()) search(temporary).text.toString() else null

    override fun onLibrarySearchChanged(text: String, temporary: Boolean) {
        val search = search(temporary)
        if (search.text.toString() != text) search.setTextAndPlaceCursorAtEnd(text)
    }

    @Composable
    override fun BookPageActions(serverId: String, bookUuid: String) {
        val done = stringResource(StringRes.web_site_link_copied)
        val copyLabel = stringResource(StringRes.web_site_copy_link)
        EmberTooltip(copyLabel) {
            IconButton(
                onClick = { jsCopy(jsOrigin() + HomeDestination.BookDetail(serverId, bookUuid).address(), done) },
                modifier = Modifier.size(48.dp).emberFocusRing(CircleShape, offset = (-4).dp),
            ) {
                Icon(Icons.Filled.Link, copyLabel, tint = Ember.colors.ink)
            }
        }
    }

    @Composable
    override fun Frame(state: HomeFrameState, body: @Composable () -> Unit) {
        val navigation = state.navigation
        val focused = (navigation.currentDestination as? HomeDestination.LibraryVisit)?.libraryBookId
        val temporaryVisit = navigation.currentBackStack.filterIsInstance<HomeDestination.LibraryVisit>().lastOrNull { it.libraryBookId != null }
        val shelf = remember(navigation, navigation.entryStateGeneration) { WebShelfViews() }
        val temporaryShelf = remember(shelf, temporaryVisit) { temporaryVisit?.let { shelf.copyForVisit() } }
        DisposableEffect(temporaryVisit) { onDispose { if (temporaryVisit != null) temporarySearch = TextFieldState() } }
        val search = search(focused != null)
        SiteAddress(navigation, state.isMiniPlayerExpanded)
        val chrome = showsTabs() && (state.showBottomBar || navigation.currentDestination?.keepsSiteHeader == true)
        val current by rememberUpdatedState(state)
        var commandBar by remember { mutableStateOf(false) }
        val searchFocus = remember { FocusRequester() }
        // Set by the header from its width: the field, its icon button (the field opens as an overlay), or nothing.
        var searchKind by remember { mutableStateOf(HeaderSearch.None) }
        var overlay by remember { mutableStateOf(SearchOverlay()) }
        LaunchedEffect(searchKind) { overlay = overlay.afterHeader(searchKind) }
        val overlayFocus = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        // A click on the empty page moves the browser's focus to the canvas but leaves Compose's on the field, so a plain
        // requestFocus does nothing (seen in a browser, 2026-11-19): let go first.
        // The overlay's own blur rule (an empty field closes it) must not see that let-go.
        var takingFocus by remember { mutableStateOf(false) }
        // try/finally: a request that throws (requester not attached yet) must not leave the blur rule off for good.
        val takeFocus: (FocusRequester) -> Unit = {
            takingFocus = true
            try { focusManager.clearFocus(force = true); it.requestFocus() } finally { takingFocus = false }
        }
        val nextTheme = nextTheme()
        val siteColumn = with(LocalDensity.current) { SiteColumnAlignment((COLUMN + PAGE_PADDING * 2).roundToPx()) }

        // A tab's link opens that tab as it was left; the current tab's link goes back to its first page, like a site's.
        // A site link opens the section's own page, not the page last seen there as the rail does.
        // Every action that changes the page passes the open page's question first (a filled catalogue form), once, whole.
        val guarded: (() -> Unit) -> Unit = { action -> current.guarded({}, action) }
        val openTab: (HomeTab) -> Unit = { tab ->
            guarded {
                current.onTabSelected(tab)
                if (tab != HomeTab.Library || navigation.currentDestination !is HomeDestination.LibraryVisit) {
                    navigation.show(tab.startDestination)
                }
            }
        }
        val actions = SiteActions(
            openTab = openTab,
            open = { destination -> guarded { navigation.show(destination) } },
            openBook = { serverId, bookUuid -> current.navigate(HomeDestination.BookDetail(serverId, bookUuid)) },
            continueReading = { current.onContinueReading() },
            addFromComputer = {
                guarded {
                    navigation.show(HomeDestination.BooksList)
                    addRequest = ++requests
                }
            },
            switchTheme = { preferences.putString(PreferencesKey.ThemeMode, nextTheme.key) },
            showShortcuts = showShortcuts,
        )

        // Typing a search on another page shows the library's results.
        LaunchedEffect(navigation, search) {
            snapshotFlow { search.text.toString() }.drop(1).collect { text ->
                if (text.isNotEmpty() && navigation.address != "/library" && navigation.currentDestination !is HomeDestination.LibraryVisit) {
                    // Keep editing on the question clears what was typed, so the next key does not ask again.
                    current.guarded({ search.clearText() }) { navigation.show(HomeDestination.BooksList) }
                }
            }
        }

        val onKey by rememberUpdatedState { key: String, ctrl: Boolean, shift: Boolean, typing: Boolean ->
            siteKey(key, ctrl, shift, typing, chrome, commandBar || shortcuts, actions, { takeFocus(searchFocus) }, searchKind, { overlay = overlay.opened() }) {
                commandBar = !commandBar
            }
        }
        DisposableEffect(Unit) {
            jsKeys { key, ctrl, shift, typing -> onKey(key, ctrl, shift, typing) }
            onDispose { jsKeysOff() }
        }

        Box(Modifier.fillMaxSize()) { // LocalWebPointerLayout comes from the web root (Main.kt)
            // Reader settings in wide Settings' pane (feature/home/ui SettingsTwoPane.kt) keep the header and footer.
            val chrome = chrome || (showsTabs() && isSettingsTwoPane() && navigation.currentTab == HomeTab.You &&
                navigation.currentDestination == HomeDestination.Settings)
            Column(Modifier.fillMaxSize().background(Ember.colors.bg)) {
                if (chrome) {
                    Header(
                        state = state,
                        search = search,
                        openTab = openTab,
                        searchFocus = searchFocus,
                        onSearchShown = { searchKind = it },
                        onSearchIcon = { overlay = overlay.opened() },
                        actions = actions,
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    // Pages span the window, so the wheel and the scrollbar work from its edges (Ember: "Lists scroll across
                    // the whole window while their rows stay in the column"); their columns start on the site column.
                    CompositionLocalProvider(
                        LocalShelfViews provides (if (focused == null) shelf else temporaryShelf ?: shelf),
                        LocalColumnAlignment provides if (chrome) siteColumn else Alignment.CenterHorizontally,
                        LocalListPaneChromeInFrame provides chrome,
                    ) {
                        Box(Modifier.fillMaxSize()) { body() }
                    }
                }
                if (chrome) Footer()
            }

            // The header's search icon (a window too narrow for the field) opens the field here, under the header.
            if (chrome && searchKind == HeaderSearch.Icon && overlay.open) {
                LaunchedEffect(overlay.focusRequests) { takeFocus(overlayFocus) }
                Box(Modifier.fillMaxWidth().padding(top = 72.dp, end = PAGE_PADDING), contentAlignment = Alignment.TopEnd) {
                    SearchField(search, overlayFocus, 280.dp, onBlur = { if (!takingFocus) overlay = overlay.blurred(search.text.isEmpty()) })
                }
            }
            if (commandBar) {
                CommandBar(
                    books = books,
                    currentlyReading = state.currentlyReading,
                    actions = actions,
                    onDismiss = { commandBar = false },
                )
            }
            if (shortcuts) ShortcutsList(onDismiss = { shortcuts = false })
        }
    }

    @Composable
    private fun Header(
        state: HomeFrameState,
        search: TextFieldState,
        openTab: (HomeTab) -> Unit,
        searchFocus: FocusRequester,
        onSearchShown: (HeaderSearch) -> Unit,
        onSearchIcon: () -> Unit,
        actions: SiteActions,
    ) {
        val colors = Ember.colors
        val page = state.navigation.currentDestination
        val hideLibraryActions = state.firstBookLibrary && (page == HomeDestination.BooksList || page is HomeDestination.LibraryVisit)
        Box(
            Modifier.fillMaxWidth().height(64.dp).background(colors.nav)
                .drawBehind { drawRect(colors.line, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
                .padding(horizontal = PAGE_PADDING),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.widthIn(max = COLUMN).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                Logo(big = true, onClick = { openTab(HomeTab.Library) })
                Row(horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
                    // The four places, as the phones' bar and the rail show them (redesign rule 1).
                    HomeTab.entries.forEach { tab ->
                        val selected = tab == state.navigation.section
                        SectionLink(stringResource(tab.labelRes), tab.startDestination.address(), selected,
                            focus = state.activeTabFocus.takeIf { selected }) { openTab(tab) }
                    }
                }
                BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    // The player keeps its minimum; the search shrinks first and goes below its own (headerRightWidths).
                    val widths = headerRightWidths(maxWidth, playing = state.nowPlaying != null)
                    SideEffect { onSearchShown(if (hideLibraryActions) HeaderSearch.None else widths.search()) }
                    DisposableEffect(Unit) { onDispose { onSearchShown(HeaderSearch.None) } }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (widths.searchIcon) HEADER_ICON_GAP else HEADER_GAP)) {
                        widths.player?.let { Box(Modifier.width(it), contentAlignment = Alignment.CenterEnd) { HeaderPlayer(state, it) } }
                        if (!hideLibraryActions) {
                            widths.search?.let { SearchField(search, searchFocus, it) }
                            if (widths.searchIcon) SearchIconButton(onSearchIcon)
                        }
                    }
                }
                // One page for every way of adding books (redesign A6), where the old menu had six doors.
                if (!hideLibraryActions && showsHeaderAdd(state.navigation.currentBackStack, twoPane = currentWideLayout().twoPane)) {
                    AddBooks { state.guarded({}) { state.navigation.show(HomeDestination.AddBooks) } }
                }
                Account(state.navigation, state.guarded)
            }
        }
    }

    @Composable
    private fun SearchIconButton(onClick: () -> Unit) {
        val colors = Ember.colors
        val label = stringResource(StringRes.web_site_search)
        EmberTooltip(label) {
            Box(
                Modifier.size(HEADER_SEARCH_ICON).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(38.dp).emberFocusRing(pill).clip(pill).border(1.dp, colors.line, pill), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Search, null, tint = colors.ink2, modifier = Modifier.size(18.dp)) } }
        }
    }

    @Composable
    private fun SearchField(search: TextFieldState, focus: FocusRequester, width: Dp, onBlur: () -> Unit = {}) {
        val colors = Ember.colors
        val focusManager = LocalFocusManager.current
        var focused by remember { mutableStateOf(false) }
        val label = stringResource(StringRes.web_site_search)
        // Focus alone never opens the library's search (open web finding W2): only text does.
        BasicTextField(
            state = search,
            modifier = Modifier.width(width).height(38.dp)
                .focusRequester(focus)
                .onFocusChanged { if (focused && !it.isFocused) onBlur(); focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    // Tab is the screen-reader bridge's (screen-reader.mjs moves the browser's focus on): Compose moving its own
                    // focus to the next control would leave that control's ring on while Tab goes on (QA-BUG-3217).
                    if (event.key == Key.Tab) return@onPreviewKeyEvent true
                    if (event.key != Key.Escape || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (search.text.isNotEmpty()) search.clearText() else focusManager.clearFocus()
                    true
                }
                .semantics { contentDescription = label },
            textStyle = TextStyle(color = colors.ink, fontSize = 14.sp, fontFamily = Ember.type.label.fontFamily),
            cursorBrush = SolidColor(colors.accent),
            lineLimits = TextFieldLineLimits.SingleLine,
            decorator = { field ->
                Row(
                    Modifier.fillMaxSize().clipFill(colors.surface, pill)
                        .border(if (focused) 2.dp else 1.dp, if (focused) colors.accent else colors.line, pill)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.Search, null, tint = colors.ink2, modifier = Modifier.size(18.dp))
                    Box(Modifier.weight(1f)) {
                        if (search.text.isEmpty()) {
                            Text(label, color = colors.ink2, fontSize = 14.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
                        }
                        field()
                    }
                    if (search.text.isEmpty() && !focused) Kbd("/")
                }
            },
        )
    }

    @Composable
    private fun AddBooks(onClick: () -> Unit) {
        val colors = Ember.colors
        val addLabel = stringResource(StringRes.web_site_add_books)
        Row(
            Modifier.height(38.dp).emberFocusRing(pill).background(colors.accent, pill).clip(pill)
                .siteLink(HomeDestination.AddBooks.address())
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = addLabel }
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Add, null, tint = colors.onAccent, modifier = Modifier.size(18.dp))
        }
    }

    @Composable
    private fun Account(navigation: HomeNavigationStateHolder, guarded: (onKeep: () -> Unit, action: () -> Unit) -> Unit) {
        val colors = Ember.colors
        var open by remember { mutableStateOf(false) }
        // The avatar is the Parrot Cloud account (owner, 2026-10-20), not the local profile.
        val auth by remember { cloudAuth().catch { emit(CloudAuthState.SignedOut) } }.collectAsState(CloudAuthState.SignedOut)
        val email = auth.signedInEmail
        val label = stringResource(StringRes.web_site_account)
        val name = email?.let { stringResource(StringRes.web_site_account_signed_in, it) }
            ?: stringResource(StringRes.web_site_account_signed_out)
        Box {
            EmberTooltip(name) {
                val signedIn = email
                // Signed out the avatar says what it is for: a pill, not a bare person icon.
                val shape = if (signedIn == null) pill else CircleShape
                Box(
                    Modifier.height(34.dp).then(if (signedIn == null) Modifier.widthIn(min = HEADER_ACCOUNT_SIGNED_IN) else Modifier.size(HEADER_ACCOUNT_SIGNED_IN))
                        .emberFocusRing(shape)
                        .then(if (signedIn == null) Modifier.border(1.5.dp, colors.accent, shape) else Modifier.background(colors.catalogueCovers.first(), shape))
                        .clip(shape)
                        .clickable(role = Role.Button) { if (signedIn == null) guarded({}) { navigation.show(HomeDestination.SyncAndBackup) } else open = true }
                        .then(if (signedIn == null) Modifier.siteLink(HomeDestination.SyncAndBackup.address()) else Modifier)
                        .semantics { contentDescription = name },
                    contentAlignment = Alignment.Center,
                ) {
                    if (signedIn != null) Text(
                        accountInitial(signedIn),
                        color = colors.catalogueCoverInk,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        modifier = Modifier.clearAndSetSemantics {},
                    ) else Row(
                        Modifier.padding(horizontal = 12.dp).clearAndSetSemantics {},
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Person, null, tint = colors.accent, modifier = Modifier.size(18.dp))
                        Text(stringResource(StringRes.web_site_sign_in), color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
            // Ember's menu: focus on the first row when it opens, Up and Down walk the rows, Tab and Esc
            // close it, and the focus goes back to the button (AriaStates.kt).
            if (open) DisposableEffect(Unit) {
                // The browser's Tab never reaches Compose (screen-reader.mjs takes it): it asks here.
                jsOnMenuTab { open = false }
                onDispose { jsOnMenuTab(null) }
            }
            // Only a signed-in avatar has a menu; the signed-out pill goes straight to Parrot Cloud.
            if (open && email != null) EmberAnchoredMenu(onDismiss = { open = false }, label = label, width = 300.dp) {
                val cloud = HomeDestination.SyncAndBackup
                val status by remember { sync.observeStatus().catch { emit(SyncStatus.Disabled) } }.collectAsState(SyncStatus.Disabled)
                MenuNote(stringResource(StringRes.web_site_signed_in_as, email))
                EmberMenuItem(stringResource(StringRes.web_site_cloud), { open = false; guarded({}) { navigation.show(cloud) } },
                    Modifier.siteLink(cloud.address()), subtitle = syncLine(status))
            }
        }
    }

    /** A line of the account menu that only informs: two lines at most, not a stop for the arrow keys. */
    @Composable
    private fun MenuNote(text: String) {
        Text(
            text = text,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = Ember.colors.ink2,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }

    /** The Parrot Cloud row's state line under "Signed in as". */
    @Composable
    private fun syncLine(status: SyncStatus): String = when (status) {
        is SyncStatus.Running -> stringResource(StringRes.parrot_cloud_syncing)
        is SyncStatus.Offline -> stringResource(StringRes.web_site_cloud_row_offline)
        is SyncStatus.Failed -> stringResource(StringRes.web_site_cloud_row_problem)
        else -> stringResource(StringRes.web_site_cloud_row_synced)
    }

    /** Listening continues as the header controls open over the current page. */
    @Composable
    private fun HeaderPlayer(state: HomeFrameState, width: Dp) {
        val info = state.nowPlaying ?: return
        val colors = Ember.colors
        val now by produceState<MediaNow?>(null) {
            while (true) {
                value = readMediaNow()
                delay(500)
            }
        }
        val openLabel = stringResource(StringRes.mini_player_listening_controls, info.bookTitle)
        val parts = headerPlayerParts(width)
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().height(48.dp).clipFill(colors.surface, pill)
                .border(2.dp, colors.accent, pill).padding(start = 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (parts.info) Row(
                Modifier.weight(1f).fillMaxHeight().emberFocusRing(pill, offset = (-2).dp).clip(pill)
                    .then(state.nowPlayingFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .clickable(role = Role.Button) { state.onOpenNowPlaying() }
                    .clearAndSetSemantics { contentDescription = openLabel },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CoilImage(
                    data = info.coverUrl,
                    cacheKey = info.bookUuid,
                    modifier = Modifier.size(30.dp, 40.dp).clipFill(colors.track, RoundedCornerShape(3.dp)),
                    contentScale = ContentScale.Crop,
                    contentDescription = null,
                )
                Column(Modifier.widthIn(max = 220.dp)) {
                    Text(info.bookTitle, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 17.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    now?.let { playing ->
                        Text(
                            listOf(playing.chapter, "${formatClockTime(playing.positionMs.toLong())} / ${formatClockTime(playing.durationMs.toLong())}")
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            color = colors.ink2, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(Modifier.weight(1f).height(5.dp).clipFill(colors.track, pill)) {
                    val part = now?.let { if (it.durationMs > 0) (it.positionMs / it.durationMs).toFloat().coerceIn(0f, 1f) else 0f } ?: 0f
                    Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(colors.accent))
                }
            }
            // Under 350 dp the cover and title are gone: a small button keeps a way to open the player.
            if (parts.open) RoundButton(
                Icons.Filled.KeyboardArrowUp, openLabel,
                modifier = if (parts.info) Modifier else state.nowPlayingFocus?.let { Modifier.focusRequester(it) } ?: Modifier,
            ) { state.onOpenNowPlaying() }
            if (parts.skip && now != null) RoundButton(Icons.Filled.Replay10, stringResource(StringRes.web_player_back)) { jsNarrationSkip(false) }
            val playPauseLabel = stringResource(if (state.isPlaying) StringRes.web_player_pause else StringRes.web_player_play)
            EmberTooltip(playPauseLabel) {
                Box(
                    Modifier.size(36.dp).emberFocusRing(CircleShape).background(colors.accent, CircleShape).clip(CircleShape)
                        .clickable(role = Role.Button) { state.onPlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        playPauseLabel,
                        tint = colors.onAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (parts.skip && now != null) RoundButton(Icons.Filled.Forward10, stringResource(StringRes.web_player_forward)) { jsNarrationSkip(true) }
            // The speed is the reader's setting: shown here, changed in the reader.
            if (parts.speed) now?.let { playing ->
                Text(
                    speed(playing.rate),
                    color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    modifier = Modifier.height(28.dp).border(1.dp, colors.chipBorder, pill).padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }

    @Composable
    private fun Footer() {
        val colors = Ember.colors
        val version = remember { jsVersion() }
        Box(
            Modifier.fillMaxWidth().height(64.dp).background(colors.nav)
                .drawBehind { drawRect(colors.line, Offset.Zero, Size(size.width, 1.dp.toPx())) }
                .padding(horizontal = PAGE_PADDING),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.widthIn(max = COLUMN).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Logo(big = false, onClick = null)
                listOf(
                    StringRes.web_site_help to ParrotWebsite.HELP,
                    StringRes.web_site_privacy to ParrotWebsite.PRIVACY,
                    StringRes.web_site_terms to ParrotWebsite.TERMS,
                    StringRes.web_site_android_app to ANDROID_APP_ADDRESS,
                ).forEach { (label, address) ->
                    Text(
                        stringResource(label), color = colors.ink2, fontSize = 14.sp,
                        modifier = Modifier.emberFocusRing(RoundedCornerShape(4.dp)).siteLink(address).clickable(role = Role.Button) { jsOpen(address) },
                    )
                }
                rememberInstallApp()?.let { install ->
                    Text(
                        stringResource(StringRes.web_install_button), color = colors.ink2, fontSize = 14.sp,
                        modifier = Modifier.emberFocusRing(RoundedCornerShape(4.dp)).clickable(role = Role.Button, onClick = install),
                    )
                }
                Box(Modifier.weight(1f))
                Text(stringResource(StringRes.web_site_version, version), color = colors.ink2, fontSize = 14.sp)
            }
        }
    }
}

/** What the header, the command bar and the keys can do. */
internal class SiteActions(
    val openTab: (HomeTab) -> Unit,
    val open: (HomeDestination) -> Unit,
    val openBook: (serverId: String, bookUuid: String) -> Unit,
    val continueReading: () -> Unit,
    val addFromComputer: () -> Unit,
    val switchTheme: () -> Unit,
    val showShortcuts: () -> Unit,
)

private var goPressed: TimeMark? = null

/**
 * The site's keys, from the page (shell.js), since Compose hears keys only where its focus is.
 * True: the key is taken. While the header is hidden (the reader, narrow windows) the app's own
 * keys stay as they are.
 */
private fun siteKey(
    key: String, ctrl: Boolean, shift: Boolean, typing: Boolean,
    chrome: Boolean, dialogOpen: Boolean, actions: SiteActions, focusSearch: () -> Unit, search: HeaderSearch,
    openSearch: () -> Unit, toggleCommandBar: () -> Unit,
): Boolean {
    if (!chrome) return false
    val letter = key.lowercase()
    if (ctrl && letter == "k") return true.also { toggleCommandBar() }
    if (dialogOpen) return false
    if (ctrl && shift && letter == "l") return true.also { actions.switchTheme() }
    if (ctrl && !shift && letter == "o") return true.also { actions.addFromComputer() }
    if (typing || ctrl) return false
    val afterGo = goPressed?.let { it.elapsedNow() < 1.5.seconds } == true
    goPressed = null
    return when {
        afterGo && letter == "l" -> true.also { actions.openTab(HomeTab.Library) }
        afterGo && letter == "s" -> true.also { actions.open(HomeDestination.Statistics) }
        letter == "g" && !shift -> true.also { goPressed = TimeSource.Monotonic.markNow() }
        slashAction(key, typing, ctrl, chrome, search) == SlashAction.FocusSearch -> true.also { focusSearch() }
        slashAction(key, typing, ctrl, chrome, search) == SlashAction.OpenSearch -> true.also { openSearch() }
        key == "?" -> true.also { actions.showShortcuts() }
        else -> false
    }
}

/** A pointer that hovers (a mouse or trackpad), before any pointer event says otherwise. */
private fun jsFinePointer(): Boolean = js("globalThis.matchMedia('(hover: hover) and (pointer: fine)').matches")

/**
 * Provides [LocalWebPointerLayout] (design/WEB_WIDE_LAYOUTS_DESIGN.md): true while the last pointer
 * was a mouse and the window is at least 600 wide. Touch switches back to the phone's sheets.
 */
@Composable
internal fun ProvideWebPointerLayout(content: @Composable () -> Unit) {
    var mouse by remember { mutableStateOf(jsFinePointer()) }
    val on = mouse && LocalWindowWidthClass.current != WindowWidthClass.Compact
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull() ?: continue
                    mouse = change.type == PointerType.Mouse
                }
            }
        },
    ) {
        CompositionLocalProvider(LocalWebPointerLayout provides on, content = content)
    }
}

@Composable
private fun nextTheme(): ThemeMode = when {
    Ember.style.isEink -> ThemeMode.Night
    Ember.colors.bg.luminance() < 0.5f -> ThemeMode.Day
    else -> ThemeMode.Eink
}

@Composable
private fun Logo(big: Boolean, onClick: (() -> Unit)?) {
    val colors = Ember.colors
    val mark = if (big) 30.dp else 22.dp
    val label = stringResource(StringRes.web_site_home)
    Row(
        Modifier.then(
            if (onClick == null) Modifier.clearAndSetSemantics {}
            else Modifier.emberFocusRing(RoundedCornerShape(8.dp)).siteLink(HomeDestination.BooksList.address()).clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics { contentDescription = label },
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LogoMark(mark)
        Text("Parrot", style = Ember.type.screenTitle.copy(fontSize = if (big) 24.sp else 18.sp, lineHeight = if (big) 28.sp else 22.sp,
            fontWeight = FontWeight.Bold), color = colors.ink)
    }
}

/** Parrot's mark, drawn. */
@Composable
internal fun LogoMark(mark: Dp) {
    val colors = Ember.colors
    Box(Modifier.size(mark).background(colors.accent, RoundedCornerShape(mark * 0.3f))) {
        Box(
            Modifier.offset(mark * 0.27f, mark * 0.23f).size(mark * 0.47f, mark * 0.53f)
                .background(colors.onAccent.copy(alpha = .85f), RoundedCornerShape(50, 50, 12, 50)),
        )
    }
}

/** A section link in the header: the current one is underlined. */
@Composable
private fun SectionLink(label: String, address: String?, selected: Boolean, focus: FocusRequester? = null, onClick: () -> Unit) {
    val colors = Ember.colors
    val underline = colors.accentText
    Text(
        label,
        color = if (selected) colors.accentText else colors.ink2,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        modifier = Modifier.emberFocusRing(RoundedCornerShape(4.dp)).siteLink(address)
            .then(focus?.let { Modifier.focusRequester(it) } ?: Modifier)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .drawBehind {
                if (selected) drawRect(underline, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx()))
            }
            .padding(vertical = 8.dp),
    )
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    EmberTooltip(label) {
        Box(
            modifier.size(32.dp).emberFocusRing(CircleShape).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, tint = Ember.colors.ink2, modifier = Modifier.size(22.dp)) }
    }
}

/** A key as drawn on a keycap. */
@Composable
internal fun Kbd(text: String, size: TextUnit = 12.sp) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(6.dp)
    Text(
        text, color = colors.ink2, fontSize = size, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(colors.bg, shape).border(1.dp, colors.chipBorder, shape).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/** Narration's last report (media-session.mjs). */
private class MediaNow(val playing: Boolean, val chapter: String, val positionMs: Double, val durationMs: Double, val rate: Double)

private fun readMediaNow(): MediaNow? {
    val json = runCatching { Json.parseToJsonElement(jsMediaNow()) as? JsonObject }.getOrNull() ?: return null
    fun number(name: String) = json[name]?.jsonPrimitive?.doubleOrNull ?: 0.0
    return MediaNow(
        playing = json["playing"]?.jsonPrimitive?.booleanOrNull == true,
        chapter = json["chapter"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        positionMs = number("positionMs"),
        durationMs = number("durationMs"),
        rate = number("rate").takeIf { it > 0 } ?: 1.0,
    )
}

private fun speed(rate: Double): String = "${formatPlaybackRate(rate)}×"
