@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.ui.compose.PageAddress
import com.retro99.books.domain.model.BookType
import com.github.michaelbull.result.getOrElse
import com.retro99.reader.domain.usecase.ObserveAllBooksWithProgressUseCase
import com.retro99.home.ui.navigation.HomeDestination
import com.retro99.home.ui.navigation.HomeNavigationStateHolder
import com.retro99.home.ui.navigation.HomeTab
import com.retro99.home.ui.navigation.SettingsSection
import com.retro99.home.ui.navigation.SiteHistoryMove
import com.retro99.home.ui.navigation.siteHistoryMove
import com.retro99.home.ui.navigation.catalogueAddress
import com.retro99.home.ui.navigation.catalogueDestinationAt
import com.retro99.home.ui.navigation.linkTab
import com.retro99.home.ui.navigation.settingsAddress
import com.retro99.home.ui.navigation.settingsDestinationAt
import com.retro99.home.ui.navigation.settingsTitleRes
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject
import resources.translations.catalogue_downloads_title
import resources.translations.catalogue_type_name
import resources.translations.add_books_free_row
import resources.translations.home_tab_series
import resources.translations.home_tab_settings
import resources.translations.home_tab_statistics
import resources.translations.home_tab_saved
import resources.translations.web_site_add_books
import resources.translations.web_site_library

// The page's side is shell.js ("Page addresses").
private fun jsRouteStart(onPop: (String, String) -> Unit): Unit = js("globalThis.parrotShell.route.start(onPop)")
private fun jsRouteStop(): Unit = js("globalThis.parrotShell.route.stop()")
private fun jsRoutePath(): String = js("globalThis.parrotShell.route.path()")
private fun jsRouteGo(path: String, visit: String): Unit = js("globalThis.parrotShell.route.go(path, visit)")
private fun jsRouteReplace(path: String, visit: String): Unit = js("globalThis.parrotShell.route.replace(path, visit)")
private fun jsTitle(title: String): Unit = js("globalThis.parrotShell.route.title(title)")
private fun jsEncode(text: String): String = js("encodeURIComponent(text)")
private fun jsDecode(text: String): String? = js("(() => { try { return decodeURIComponent(text); } catch (_) { return null; } })()")
private fun jsRouteForward(): Unit = js("history.forward()")
internal fun jsOrigin(): String = js("location.origin")

private val readerPaths = mapOf(BookType.EBOOK to "read", BookType.AUDIOBOOK to "listen", BookType.READALOUD to "read-aloud")

/** A destination's own address; null for one shown over a page (sheets, pickers, catalogue pages), which keeps that page's. */
internal fun HomeDestination.address(): String? = when (this) {
    HomeDestination.HomeScreen -> PageAddress.HOME
    HomeDestination.You -> PageAddress.YOU
    HomeDestination.BooksList -> "/library"
    is HomeDestination.LibraryVisit -> "/library/visit" + (libraryBookId?.let { "/" + PageAddress.encodePart(it) } ?: "")
    HomeDestination.SeriesList -> "/series"
    HomeDestination.AddBooks -> "/add-books"
    is HomeDestination.SeriesDetail -> PageAddress.series(seriesUuid, seriesName)
    is HomeDestination.BookDetail -> PageAddress.book(serverId, bookUuid)
    is HomeDestination.Reader -> "/" + readerPaths.getValue(bookType) + "/" + PageAddress.bookPath(serverId, bookUuid)
    HomeDestination.Statistics -> PageAddress.STATISTICS
    is HomeDestination.NotesHighlights -> if (bookKey == null) PageAddress.NOTES else null
    HomeDestination.CatalogueSources -> "/free-books"
    HomeDestination.CatalogueDownloads -> "/free-books/downloads"
    is HomeDestination.CatalogueBrowse, is HomeDestination.CatalogueSettings, is HomeDestination.FreeBooksPreset -> catalogueAddress()
    else -> settingsAddress()
}

/** The page at [path], or null when no page has it. */
internal fun destinationAt(path: String): HomeDestination? {
    val parts = path.split('/').filter { it.isNotEmpty() }.map { jsDecode(it) ?: return null }
    val rest = parts.drop(1)
    fun <T> book(make: (String, String) -> T): T? = when (rest.size) {
        1 -> make(LOCAL_SERVER_ID, rest[0])
        2 -> make(rest[0], rest[1])
        else -> null
    }
    val readerType = readerPaths.entries.firstOrNull { it.value == parts.firstOrNull() }?.key
    return when {
        parts.isEmpty() -> HomeDestination.BooksList
        parts.take(2) == listOf("library", "visit") && parts.size in 2..3 -> HomeDestination.LibraryVisit(parts.getOrNull(2))
        readerType != null -> book { serverId, uuid -> HomeDestination.Reader(serverId, uuid, readerType) }
        parts[0] == "book" -> book(HomeDestination::BookDetail)
        parts[0] == "series" && rest.size == 2 -> HomeDestination.SeriesDetail(rest[0], rest[1])
        // Before 2026-10-20 the Series tab was Browse: its old addresses open the same pages.
        parts[0] == "browse" && rest.size == 3 && rest[0] == "series" -> HomeDestination.SeriesDetail(rest[1], rest[2])
        catalogueDestinationAt(parts) != null -> catalogueDestinationAt(parts)
        parts[0] == "settings" -> settingsDestinationAt("/" + parts.joinToString("/"))
        else -> when (parts.joinToString("/")) {
            "home" -> HomeDestination.HomeScreen
            "you" -> HomeDestination.You
            "library" -> HomeDestination.BooksList
            "series", "browse" -> HomeDestination.SeriesList
            "add-books" -> HomeDestination.AddBooks
            "stats" -> HomeDestination.Statistics
            "notes" -> HomeDestination.NotesHighlights()
            // /get-books was this page's address until 2026-11-27: old links open the same pages.
            "free-books", "get-books" -> HomeDestination.CatalogueSources
            "free-books/downloads", "get-books/downloads" -> HomeDestination.CatalogueDownloads
            else -> null
        }
    }
}

/** The header's section for the page shown; null for pages outside the sections (a book's notes, getting books), whatever tab holds them. */
internal val HomeNavigationStateHolder.section: HomeTab?
    // One book's notes have no address of their own, so the page under them (the book) would name the tab.
    get() = if (currentTab != HomeTab.Saved && currentDestination is HomeDestination.NotesHighlights) null else when (currentBackStack.lastOrNull { it.address() != null }) {
        is HomeDestination.LibraryVisit -> HomeTab.Library
        HomeDestination.CatalogueSources, HomeDestination.CatalogueDownloads, is HomeDestination.FreeBooksPreset, is HomeDestination.CatalogueBrowse, is HomeDestination.CatalogueSettings -> null
        else -> currentTab
    }

/** The address of the page the app shows. */
internal val HomeNavigationStateHolder.address: String
    get() = currentBackStack.asReversed().firstNotNullOfOrNull { it.address() } ?: "/library"

/** Nested feeds and publications share a public URL. Only opaque ids go into browser history. */
private const val LISTENING_VISIT = ":listening"

private data class SiteEntry(val path: String, val visit: String = "") {
    val isListening: Boolean get() = visit.endsWith(LISTENING_VISIT)
    fun listening() = copy(visit = visit + LISTENING_VISIT)
    fun opener() = copy(visit = visit.removeSuffix(LISTENING_VISIT))
}

private class SiteVisits {
    private val session = kotlin.random.Random.nextLong().toString(36)
    private val pages = mutableMapOf<Pair<Int, HomeDestination>, SiteEntry>()

    fun entry(stack: List<HomeDestination>, generation: Int): SiteEntry {
        val path = stack.asReversed().firstNotNullOfOrNull { it.address() } ?: "/library"
        val page = stack.lastOrNull { !it.staysAtOpenersAddress } ?: return SiteEntry(path)
        if (page !is HomeDestination.CataloguePublication && (page !is HomeDestination.CatalogueBrowse || page.targetRef == null)) {
            return SiteEntry(path)
        }
        return pages.getOrPut(generation to page) { SiteEntry(path, "$session-${pages.size}") }
    }

    fun target(entry: SiteEntry, generation: Int): HomeDestination? =
        if (entry.visit.isEmpty()) null else pages.entries.firstOrNull { it.value == entry && it.key.first == generation }?.key?.second
}

/** Shows [target]: back down to it where a tab has it (Back and Forward walk the tabs' pages), else opened anew. */
internal fun HomeNavigationStateHolder.show(target: HomeDestination) {
    if ((target == HomeDestination.AddBooks || target == HomeDestination.CatalogueSources || target is HomeDestination.BookDetail) &&
        currentBackStack.any { it is HomeDestination.LibraryVisit }) {
        navigateTo(target)
        return
    }
    val address = target.address()
    for (tab in listOf(currentTab) + HomeTab.entries.minus(currentTab)) {
        val stack = backStacks.getValue(tab)
        val index = stack.indexOfLast { it == target || (address != null && it.address() == address) }
        if (index < 0) continue
        switchTab(tab)
        while (stack.size > index + 1) stack.removeAt(stack.lastIndex)
        return
    }
    switchTab(target.linkTab(currentTab))
    navigateTo(target, popToExisting = false) // the web never pops back to a repeat
}

/**
 * Gives every home page its own address and tab title, and makes the browser's Back and Forward
 * walk them (shell.js). Back to the page the app's own Back would show goes through the app's Back
 * ([browserBack]), so a search, sheet or reader panel closes first, as on Android.
 */
@Composable
internal fun SiteAddress(navigation: HomeNavigationStateHolder, isMiniPlayerExpanded: () -> Boolean) {
    val scope = rememberCoroutineScope()
    val visits = remember(navigation) { SiteVisits() }
    val listeningPanelOpen by rememberUpdatedState(isMiniPlayerExpanded)
    fun entryFor(stack: List<HomeDestination>, generation: Int): SiteEntry {
        val page = visits.entry(stack, generation)
        return if (listeningPanelOpen()) page.listening() else page
    }
    fun currentEntry() = entryFor(navigation.currentBackStack, navigation.entryStateGeneration)
    DisposableEffect(navigation) {
        // A typed address wins over the restored page. A stale visit id falls back to the public source.
        val first = jsRoutePath()
        if (first != "/") (destinationAt(first) ?: HomeDestination.BooksList).takeIf { it.address() != navigation.address }?.let(navigation::show)
        currentEntry().let { jsRouteReplace(it.path, it.visit) }
        jsRouteStart { path, visit ->
            val popped = SiteEntry(path, visit)
            val current = currentEntry()
            val entry = if (popped.isListening && !listeningPanelOpen()) {
                popped.opener().also { jsRouteReplace(it.path, it.visit) }
            } else popped
            if (current.isListening && entry == current.opener()) {
                browserBack?.invoke()
                // If Back closed a setting, immediately reuse Listening's forward entry for the next Back.
                if (listeningPanelOpen()) jsRouteForward()
                return@jsRouteStart
            }
            val generation = navigation.entryStateGeneration
            val stack = navigation.currentBackStack
            val back = if (stack.size > 1) visits.entry(stack.dropLast(1), generation)
                else navigation.backDestination?.let { visits.entry(listOf(it), generation) }
            when {
                entry == current && current.isListening -> Unit
                listeningPanelOpen() && browserBack != null -> browserBack?.invoke()
                navigation.currentDestination?.staysAtOpenersAddress == true && browserBack != null -> browserBack?.invoke()
                entry == current -> Unit
                entry == back && browserBack != null -> browserBack?.invoke()
                else -> navigation.show(visits.target(entry, generation) ?: destinationAt(path) ?: HomeDestination.BooksList)
            }
            // A sheet or leave confirmation can consume Back. Put its page back into the address bar.
            scope.launch {
                delay(300)
                currentEntry().let { jsRouteGo(it.path, it.visit) }
            }
        }
        onDispose { jsRouteStop() }
    }
    LaunchedEffect(navigation) {
        var shown = navigation.currentTab to navigation.currentBackStack.toList()
        var shownEntry = currentEntry()
        snapshotFlow {
            val stack = navigation.currentBackStack.toList()
            Triple(navigation.currentTab, stack, entryFor(stack, navigation.entryStateGeneration))
        }.collect { (tab, stack, entry) ->
            val move = siteHistoryMove(shown.second, stack, sameTab = shown.first == tab)
            if (entry != shownEntry) {
                when {
                    // Open book takes the panel's history slot, so Back returns directly to its opener.
                    shownEntry.isListening && !entry.isListening && entry != shownEntry.opener() ->
                        jsRouteReplace(entry.path, entry.visit)
                    move == SiteHistoryMove.Replace && shownEntry.isListening == entry.isListening ->
                        jsRouteReplace(entry.path, entry.visit)
                    else -> jsRouteGo(entry.path, entry.visit)
                }
            }
            shown = tab to stack
            shownEntry = entry
        }
    }
    val books = koinInject<ObserveAllBooksWithProgressUseCase>()
    LaunchedEffect(navigation) {
        snapshotFlow { navigation.currentBackStack.lastOrNull { it.address() != null } to navigation.currentTab }
            .collectLatest { (page, tab) -> jsTitle(pageTitle(page, tab, books)?.let { "$it · Parrot" } ?: "Parrot") }
    }
}

private suspend fun pageTitle(page: HomeDestination?, tab: HomeTab, books: ObserveAllBooksWithProgressUseCase): String? = when (page) {
    is HomeDestination.BookDetail -> bookTitle(books, page.serverId, page.bookUuid)
    is HomeDestination.Reader -> bookTitle(books, page.serverId, page.bookUuid)
    is HomeDestination.SeriesDetail -> page.seriesName
    HomeDestination.SeriesList -> getString(StringRes.home_tab_series)
    HomeDestination.Statistics -> getString(StringRes.home_tab_statistics)
    HomeDestination.BooksList, is HomeDestination.LibraryVisit -> getString(StringRes.web_site_library)
    HomeDestination.AddBooks -> getString(StringRes.web_site_add_books)
    is HomeDestination.NotesHighlights -> getString(StringRes.home_tab_saved)
    HomeDestination.CatalogueSources, is HomeDestination.FreeBooksPreset -> getString(StringRes.add_books_free_row)
    HomeDestination.CatalogueDownloads -> getString(StringRes.catalogue_downloads_title)
    is HomeDestination.CatalogueBrowse -> getString(StringRes.catalogue_type_name)
    is HomeDestination.CatalogueSettings -> "${getString(StringRes.catalogue_type_name)} · ${getString(StringRes.home_tab_settings)}"
    // A Settings section or subscreen: "Reading · Settings".
    HomeDestination.AppSettings -> getString(StringRes.home_tab_settings)
    null -> getString(tab.labelRes)
    else -> page.settingsTitleRes?.let { "${getString(it)} · ${getString(StringRes.home_tab_settings)}" } ?: getString(tab.labelRes)
}

// The library's own list (books in this browser and on servers), each copy on its own.
private suspend fun bookTitle(books: ObserveAllBooksWithProgressUseCase, serverId: String, bookUuid: String) =
    books(groupLinked = false).first().getOrElse { emptyList() }
        .firstOrNull { it.book.serverId == serverId && it.book.uuid == bookUuid }?.book?.title

/** Startup self-check, like the kept-screen one: every page comes back from its own address. */
internal fun checkAddresses() {
    val pages = listOf(
        HomeDestination.HomeScreen, HomeDestination.You, HomeDestination.BooksList, HomeDestination.LibraryVisit(), HomeDestination.LibraryVisit("local edition"), HomeDestination.AddBooks, HomeDestination.SeriesList, HomeDestination.SeriesDetail("s 1", "Pride & Prejudice/1"),
        HomeDestination.SeriesDetail("č", "Čas ü 😀 #?%"),
        HomeDestination.BookDetail(LOCAL_SERVER_ID, "a-1"), HomeDestination.BookDetail("cloud", "b 2"),
        HomeDestination.Reader(LOCAL_SERVER_ID, "a-1", BookType.EBOOK), HomeDestination.Reader("abs", "c", BookType.AUDIOBOOK),
        HomeDestination.Reader("st", "d", BookType.READALOUD), HomeDestination.Statistics, HomeDestination.AppSettings,
        HomeDestination.Settings, HomeDestination.ServerManagement, HomeDestination.SyncAndBackup,
        HomeDestination.Diagnostics, HomeDestination.RecapSettings, HomeDestination.Readwise, HomeDestination.KosyncSync, HomeDestination.Hardcover, HomeDestination.NotesHighlights(), HomeDestination.CatalogueSources,
        HomeDestination.CatalogueDownloads, HomeDestination.CloudPreparedAudio,
        HomeDestination.FreeBooksPreset("gutenberg"), HomeDestination.CatalogueBrowse("cat-1_A"), HomeDestination.CatalogueSettings("cat-1_A"),
    ) + SettingsSection.entries.map(HomeDestination::SettingsSectionPage)
    val problems = pages.filter { destinationAt(it.address()!!) != it }.map { it.address() } +
        listOf("/", "/nope", "/book", "/book/a/b/c", "/book/%E0%A4%A").filter { destinationAt(it) != null && it != "/" } +
        listOf("/browse" to HomeDestination.SeriesList, "/browse/series/s/Dune" to HomeDestination.SeriesDetail("s", "Dune"))
            .filter { (path, page) -> destinationAt(path) != page }.map { it.first } +
        listOf("Pride & Prejudice/1", "Čas ü 😀 #?%", "a-b_c.d!~*'() +").filter { PageAddress.encodePart(it) != jsEncode(it) }
    if (problems.isNotEmpty()) println("PARROTWEB page-address self-check FAILED: $problems")
}
