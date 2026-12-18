package com.retro99.parrot

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.home.ui.navigation.HomeDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The web front page and first screen (landing report 2026-10-19, P1 #1-#3). The front page is
 * themed with [appEmberMode], the mode App() opens in, so its hand-off changes no colours.
 */
class FrontPageTest {

    @Test
    fun aReturnableShelfHasItsUsualAddBooksAction() {
        val publication = HomeDestination.CataloguePublication("wiki", "entry")
        for (visit in listOf(HomeDestination.LibraryVisit(), HomeDestination.LibraryVisit("book"))) {
            assertTrue(showsHeaderAdd(listOf(library, HomeDestination.AddBooks, publication, visit), twoPane = true))
        }
    }

    @Test
    fun `a new visitor gets the app's mode on the front page with a light browser follows it`() {
        assertEquals(EmberMode.Day, appEmberMode(ThemeMode.System.key, isSystemDark = false, isEinkDevice = false))
    }

    @Test
    fun `a new visitor gets the app's mode on the front page with a dark browser`() {
        assertEquals(EmberMode.Night, appEmberMode(ThemeMode.System.key, isSystemDark = true, isEinkDevice = false))
    }

    @Test
    fun `a visitor who chose to follow the browser gets Day on the front page in a light browser`() {
        assertEquals(EmberMode.Day, appEmberMode(ThemeMode.System.key, isSystemDark = false, isEinkDevice = false))
    }

    @Test
    fun `the header has no buttons below 600 dp`() {
        assertFalse(frontPageHeaderHasActions(320.dp))
        assertFalse(frontPageHeaderHasActions(390.dp))
        assertFalse(frontPageHeaderHasActions(599.dp))
    }

    @Test
    fun `the header has its two buttons from 600 dp`() {
        assertTrue(frontPageHeaderHasActions(600.dp))
        assertTrue(frontPageHeaderHasActions(1440.dp))
    }

    private val library = HomeDestination.BooksList
    private val book = HomeDestination.BookDetail("s", "b")

    @Test
    fun `the header Add shows on the Library root and beside an open book`() {
        assertTrue(showsHeaderAdd(listOf(library), twoPane = true))
        assertTrue(showsHeaderAdd(listOf(library, book), twoPane = true), "QA-BUG-1065: Library list pane on screen")
        assertTrue(showsHeaderAdd(listOf(library, HomeDestination.SeriesDetail("x", "X")), twoPane = true))
    }

    @Test
    fun `the header Add stays off a book that fills the window`() {
        assertFalse(showsHeaderAdd(listOf(library, book), twoPane = false), "Book details keeps Read as its one action")
        assertFalse(showsHeaderAdd(listOf(HomeDestination.You), twoPane = true))
    }

    private val series = HomeDestination.SeriesDetail("x", "X")

    @Test
    fun `the header Add shows for Library then a series then a book with the list pane beside it`() {
        assertTrue(showsHeaderAdd(listOf(library, series, book), twoPane = true))
        assertFalse(showsHeaderAdd(listOf(library, series, book), twoPane = false))
    }

    @Test
    fun `the header Add shows when the Library is the top of another tab's stack`() {
        assertTrue(showsHeaderAdd(listOf(HomeDestination.You, library), twoPane = true))
        assertTrue(showsHeaderAdd(listOf(HomeDestination.You, library), twoPane = false))
    }

    @Test
    fun `the header Add is off on the page for adding books itself`() {
        assertFalse(showsHeaderAdd(listOf(library, HomeDestination.AddBooks), twoPane = true))
        assertFalse(showsHeaderAdd(listOf(library, book, HomeDestination.AddBooks), twoPane = true))
    }

    @Test
    fun `the header Add is off beside another tab's pages`() {
        assertFalse(showsHeaderAdd(listOf(HomeDestination.You, HomeDestination.Statistics), twoPane = true))
        assertFalse(showsHeaderAdd(listOf(HomeDestination.You, library, book), twoPane = true))
    }

    @Test
    fun `the header search fills up to 420 dp when nothing plays`() {
        assertEquals(420.dp, headerRightWidths(available = 800.dp, playing = false).search)
        assertEquals(300.dp, headerRightWidths(available = 300.dp, playing = false).search)
        assertEquals(null, headerRightWidths(available = 800.dp, playing = false).player)
    }

    @Test
    fun `beside the player the search is 200 dp and the player takes the rest up to 560 dp`() {
        val wide = headerRightWidths(available = 900.dp, playing = true)
        assertEquals(200.dp, wide.search)
        assertEquals(560.dp, wide.player)
        val mid = headerRightWidths(available = 600.dp, playing = true)
        assertEquals(200.dp, mid.search)
        assertEquals(600.dp - 200.dp - HEADER_GAP, mid.player)
    }

    /** Everything the header's right side draws, widths plus the gaps between items. */
    private fun HeaderRightWidths.used(): Dp {
        val items = listOfNotNull(player, search, if (searchIcon) HEADER_SEARCH_ICON else null)
        return items.fold(0.dp) { sum, w -> sum + w } + (if (searchIcon) HEADER_ICON_GAP else HEADER_GAP) * (items.size - 1).coerceAtLeast(0)
    }

    @Test
    fun `the search shrinks first then the player and the player never goes under its compact size`() {
        // Search first: the player keeps its full width while the search gives up room.
        val squeezed = headerRightWidths(available = HEADER_PLAYER_FULL + HEADER_GAP + 150.dp, playing = true)
        assertEquals(HEADER_PLAYER_FULL, squeezed.player)
        assertEquals(150.dp, squeezed.search)
        // Then the player, the search stays at its minimum.
        val tighter = headerRightWidths(available = 400.dp, playing = true)
        assertEquals(HEADER_SEARCH_MIN, tighter.search)
        assertEquals(400.dp - HEADER_GAP - HEADER_SEARCH_MIN, tighter.player)
        for (w in 0..1200) {
            val r = headerRightWidths(available = w.dp, playing = true)
            if (r.search != null) {
                assertTrue(r.search!! >= HEADER_SEARCH_MIN, "search at $w dp was ${r.search}")
                assertTrue(r.player!! >= HEADER_PLAYER_MIN, "a search field leaves the player its compact size at $w dp")
            }
            r.player?.let { assertTrue(it >= HEADER_PLAYER_SMALLEST, "player at $w dp was $it") }
        }
    }

    @Test
    fun `the header's right side never uses more than it is given at every width from 0 dp`() {
        for (playing in listOf(false, true)) for (w in 0..1400) {
            val r = headerRightWidths(available = w.dp, playing = playing)
            assertTrue(r.used() <= w.dp, "playing=$playing at $w dp used ${r.used()} ($r)")
        }
    }

    @Test
    fun `where the search field does not fit a search icon takes its place while anything fits`() {
        // QA-BUG-1097: the narrowest two-pane window (840 dp) leaves the right side about 150 dp.
        val narrowest = headerRightWidths(available = 150.dp, playing = true)
        assertEquals(null, narrowest.search)
        assertTrue(narrowest.searchIcon)
        assertEquals(HEADER_PLAYER_SMALLEST, narrowest.player)
        // a search field wherever it fits, so never both
        for (w in 0..1400) for (playing in listOf(false, true)) {
            val r = headerRightWidths(available = w.dp, playing = playing)
            assertFalse(r.search != null && r.searchIcon, "field and icon together at $w dp")
            if (r.search == null && w.dp >= HEADER_SEARCH_ICON) assertTrue(r.searchIcon, "no search of any kind at $w dp playing=$playing")
        }
        // nothing playing: the field from its own minimum, the icon under it
        assertFalse(headerRightWidths(HEADER_SEARCH_MIN, playing = false).searchIcon)
        assertTrue(headerRightWidths(HEADER_SEARCH_MIN - 1.dp, playing = false).searchIcon)
        assertFalse(headerRightWidths(HEADER_SEARCH_ICON - 1.dp, playing = false).searchIcon)
    }

    @Test
    fun `under the smallest player the player hides and the icon search comes first`() {
        val r = headerRightWidths(available = HEADER_PLAYER_SMALLEST - 1.dp, playing = true)
        // the player alone would not fit with the icon beside it, and under its smallest it is gone
        assertTrue(r.player == null || r.player!! <= HEADER_PLAYER_SMALLEST - 1.dp)
        assertEquals(null, headerRightWidths(available = 99.dp, playing = true).player)
        assertTrue(headerRightWidths(available = 99.dp, playing = true).searchIcon)
        assertEquals(HeaderRightWidths(null, null, false), headerRightWidths(available = 0.dp, playing = true))
    }

    @Test
    fun `no player pill is drawn when nothing is playing`() {
        for (w in 0..1400) assertEquals(null, headerRightWidths(available = w.dp, playing = false).player, "at $w dp")
    }

    @Test
    fun `the player sheds its title and its speed before its controls and keeps a way to open the player`() {
        val full = headerPlayerParts(HEADER_PLAYER_FULL)
        assertTrue(full.info && full.speed && full.skip && !full.open, "the title opens the player")
        val noTitle = headerPlayerParts(HEADER_PLAYER_FULL - 1.dp)
        assertTrue(!noTitle.info && noTitle.speed && noTitle.skip && noTitle.open)
        val compact = headerPlayerParts(HEADER_PLAYER_MIN)
        assertTrue(!compact.info && !compact.speed && compact.skip && compact.open)
        val smallest = headerPlayerParts(HEADER_PLAYER_SMALLEST)
        assertTrue(!smallest.info && !smallest.speed && !smallest.skip && smallest.open)
        // QA-BUG-1097 review: below 350 dp the cover and title are gone, so every width from the smallest up has an open target
        for (w in HEADER_PLAYER_SMALLEST.value.toInt()..700) {
            val parts = headerPlayerParts(w.dp)
            assertTrue(parts.info || parts.open, "an open-player target at $w dp")
            if (parts.info) assertTrue(parts.speed, "the title never shows without the speed at $w dp")
        }
    }

    @Test
    fun `the parts of a player the allocation gives fit in its width`() {
        // 6 + 8 padding, 14 dp gaps, play 36, the round buttons 32, the speed pill about 56
        fun need(p: HeaderPlayerParts): Dp {
            val items = 36 + (if (p.open) 32 else 0) + (if (p.skip) 64 else 0) + (if (p.speed) 56 else 0)
            val count = 1 + (if (p.open) 1 else 0) + (if (p.skip) 2 else 0) + (if (p.speed) 1 else 0)
            return (14 + items + 14 * (count - 1)).dp
        }
        for (w in HEADER_PLAYER_SMALLEST.value.toInt()..HEADER_PLAYER_FULL.value.toInt() - 1) {
            assertTrue(need(headerPlayerParts(w.dp)) <= w.dp, "parts at $w dp need ${need(headerPlayerParts(w.dp))}")
        }
    }

    @Test
    fun `without a playing book the search hides only under its own minimum`() {
        assertEquals(null, headerRightWidths(available = HEADER_SEARCH_MIN - 1.dp, playing = false).search)
        assertEquals(HEADER_SEARCH_MIN, headerRightWidths(available = HEADER_SEARCH_MIN, playing = false).search)
    }

    @Test
    fun `the slash key focuses the field opens the search from its icon and is left alone otherwise`() {
        fun slash(search: HeaderSearch, typing: Boolean = false, ctrl: Boolean = false, chrome: Boolean = true, key: String = "/") =
            slashAction(key, typing, ctrl, chrome, search)
        assertEquals(SlashAction.FocusSearch, slash(HeaderSearch.Field))
        assertEquals(SlashAction.OpenSearch, slash(HeaderSearch.Icon))
        assertEquals(SlashAction.None, slash(HeaderSearch.None))
        // the reader, where no header is drawn
        assertEquals(SlashAction.None, slash(HeaderSearch.Field, chrome = false))
        assertEquals(SlashAction.None, slash(HeaderSearch.Icon, chrome = false))
        // typing in any text field (the search itself, a form, the reader's page) keeps its slash
        assertEquals(SlashAction.None, slash(HeaderSearch.Field, typing = true))
        assertEquals(SlashAction.None, slash(HeaderSearch.Icon, typing = true))
        // ctrl held is a browser or site shortcut
        assertEquals(SlashAction.None, slash(HeaderSearch.Field, ctrl = true))
        assertEquals(SlashAction.None, slash(HeaderSearch.Icon, ctrl = true))
        // other keys
        assertEquals(SlashAction.None, slash(HeaderSearch.Field, key = "?"))
        // what the allocation hands the key at 840 dp's 150 dp: the icon
        assertEquals(HeaderSearch.Icon, headerRightWidths(150.dp, playing = true).search())
        assertEquals(HeaderSearch.Field, headerRightWidths(800.dp, playing = true).search())
        assertEquals(HeaderSearch.None, headerRightWidths(10.dp, playing = true).search())
    }

    @Test
    fun `an open search overlay that is blurred and holds text takes focus again on every open request`() {
        val open = SearchOverlay().opened()
        assertTrue(open.open)
        // blurred with text: it stays open (QA-BUG-1101) ...
        val blurred = open.blurred(textEmpty = false)
        assertTrue(blurred.open)
        // ... so the slash key or the icon, another open request, must ask for focus again
        assertTrue(blurred.opened().focusRequests > blurred.focusRequests)
        // blurred and empty closes it
        assertFalse(open.blurred(textEmpty = true).open)
    }

    @Test
    fun `the search overlay closes when the window widens so a shrink does not bring it back`() {
        val open = SearchOverlay().opened()
        assertEquals(open, open.afterHeader(HeaderSearch.Icon))
        assertEquals(SearchOverlay(), open.afterHeader(HeaderSearch.Field))
        assertEquals(SearchOverlay(), open.afterHeader(HeaderSearch.None))
    }

    @Test
    fun `at the narrowest two-pane width the signed-in account the search icon and the player all fit`() {
        // QA-BUG-1102: 840 dp left 150 dp beside the signed-out pill; the signed-in button is a 34 dp circle, never wider.
        assertTrue(HEADER_ACCOUNT_SIGNED_IN <= 34.dp)
        val r = headerRightWidths(available = 150.dp, playing = true)
        assertTrue(r.searchIcon)
        assertEquals(HEADER_PLAYER_SMALLEST, r.player)
        assertTrue(r.player!! + HEADER_ICON_GAP + HEADER_SEARCH_ICON <= 150.dp)
    }

    @Test
    fun `the search icon's touch target is at least 48 dp`() {
        assertTrue(HEADER_SEARCH_ICON >= 48.dp)
    }
}
