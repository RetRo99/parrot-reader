package com.retro99.parrot

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.home.ui.navigation.HomeDestination
import com.retro99.home.ui.navigation.ListDetail

// The web front page's rules (web/app LandingPage.kt, SiteFrame.kt), here so host tests reach them: web/app has no tests.

/** Below 600 dp the front page's header keeps only the wordmark; the hero holds the same two actions (landing report P1 #2). */
fun frontPageHeaderHasActions(width: Dp): Boolean = width >= 600.dp

/**
 * The wide web header's + belongs to the Library, its root or its list pane beside an open book (A5, QA-BUG-0753,
 * QA-BUG-1065): a book that fills the window keeps Read as its one filled action. It stays while a book plays, beside the header player (QA-BUG-0773).
 */
fun showsHeaderAdd(stack: List<HomeDestination>, twoPane: Boolean): Boolean =
    stack.lastOrNull() == HomeDestination.BooksList || stack.lastOrNull() is HomeDestination.LibraryVisit ||
        ListDetail.panel(stack, twoPane)?.list == HomeDestination.BooksList

/** Gap between the header player and the search. */
val HEADER_GAP = 12.dp

/** The search icon button that stands in for the field where the field does not fit (QA-BUG-1097): a 48 dp touch target (QA-BUG-1102) drawn 38 dp wide. */
val HEADER_SEARCH_ICON = 48.dp

/** The gap beside the icon: its 48 dp box carries 5 dp of empty margin per side, so the drawn gap stays [HEADER_GAP]. */
val HEADER_ICON_GAP = 2.dp

/** The signed-in account button, a circle; the signed-out pill is never narrower (QA-BUG-1102). */
val HEADER_ACCOUNT_SIGNED_IN = 34.dp

/** The smallest player: 6 + 8 padding, play 36, the open button 32 and one 14 dp gap (96 dp, rounded up). */
val HEADER_PLAYER_SMALLEST = 100.dp

/** Adds back and forward (32 dp each) and two more gaps: 14 + 36 + 32 * 3 + 4 gaps of 14 = 202 dp, rounded up. */
val HEADER_PLAYER_MIN = 205.dp

/** Compact plus the speed pill (about 56 dp and one more gap). */
private val HEADER_PLAYER_WITH_SPEED = 275.dp

/** The whole player: the speed and about 75 dp more for the cover, the start of the title and the progress bar. */
val HEADER_PLAYER_FULL = 350.dp

/** The search's icon, padding and a few letters of its label. */
val HEADER_SEARCH_MIN = 140.dp

/** The widest the header player grows, and the widest the search grows with nothing playing. */
private val HEADER_PLAYER_MAX = 560.dp
private val HEADER_SEARCH_MAX = 420.dp
private val HEADER_SEARCH_WITH_PLAYER = 200.dp

/** A width for each header item; null is an item that is not drawn. [searchIcon] stands in for a [search] that does not fit. */
data class HeaderRightWidths(val player: Dp?, val search: Dp?, val searchIcon: Boolean = false) {
    fun search(): HeaderSearch = when {
        search != null -> HeaderSearch.Field
        searchIcon -> HeaderSearch.Icon
        else -> HeaderSearch.None
    }
}

/** How the header offers the search right now: the field, its icon button, or nothing. */
enum class HeaderSearch { None, Field, Icon }

/**
 * How the header's right-hand space (what the wordmark, the four links, Add and the account leave: the layout hands the
 * function exactly that remainder, so the account is never pushed off) is shared. Nothing returned adds up to more than
 * [available]. The search field shrinks first, to [HEADER_SEARCH_MIN]; where the player would drop under its compact
 * size [HEADER_PLAYER_MIN] the field becomes the icon button; the player shrinks to [HEADER_PLAYER_SMALLEST] (play and
 * its open button) beside the icon and hides when it does not fit there (the icon stays while it fits).
 */
fun headerRightWidths(available: Dp, playing: Boolean): HeaderRightWidths {
    if (!playing) {
        return if (available >= HEADER_SEARCH_MIN) HeaderRightWidths(null, minOf(available, HEADER_SEARCH_MAX))
        else HeaderRightWidths(null, null, searchIcon = available >= HEADER_SEARCH_ICON)
    }
    val field = minOf(HEADER_SEARCH_WITH_PLAYER, available - HEADER_GAP - HEADER_PLAYER_FULL).coerceAtLeast(HEADER_SEARCH_MIN)
    if (available - HEADER_GAP - field >= HEADER_PLAYER_MIN) {
        return HeaderRightWidths(player = (available - HEADER_GAP - field).coerceAtMost(HEADER_PLAYER_MAX), search = field)
    }
    val besideIcon = available - HEADER_ICON_GAP - HEADER_SEARCH_ICON
    return when {
        besideIcon >= HEADER_PLAYER_SMALLEST -> HeaderRightWidths(besideIcon.coerceAtMost(HEADER_PLAYER_MAX), null, searchIcon = true)
        else -> HeaderRightWidths(null, null, searchIcon = available >= HEADER_SEARCH_ICON)
    }
}

/**
 * What the player of this width draws besides play: [info] (cover, title, progress; it opens the player), the [speed]
 * pill, back and forward ([skip]) and, whenever the title is gone, a small [open] button, so the compact player can
 * still open the full one (round-4 review).
 */
data class HeaderPlayerParts(val info: Boolean, val speed: Boolean, val skip: Boolean, val open: Boolean)

fun headerPlayerParts(width: Dp): HeaderPlayerParts {
    val info = width >= HEADER_PLAYER_FULL
    return HeaderPlayerParts(info = info, speed = width >= HEADER_PLAYER_WITH_SPEED, skip = width >= HEADER_PLAYER_MIN, open = !info)
}

/** What the web "/" key does. */
enum class SlashAction { None, FocusSearch, OpenSearch }

/**
 * The web "/" key: focus the header search field, or open the search from its icon where the field does not fit;
 * nothing while the header is hidden, a field is being typed in, or ctrl is held.
 */
fun slashAction(key: String, typing: Boolean, ctrl: Boolean, chrome: Boolean, search: HeaderSearch): SlashAction =
    if (key != "/" || !chrome || typing || ctrl) SlashAction.None
    else when (search) {
        HeaderSearch.Field -> SlashAction.FocusSearch
        HeaderSearch.Icon -> SlashAction.OpenSearch
        HeaderSearch.None -> SlashAction.None
    }

/**
 * The header's search overlay (the field under the icon): [focusRequests] counts every open request, so one that arrives
 * while the overlay is already open, blurred and holding text still asks for focus (QA-BUG-1101).
 */
data class SearchOverlay(val open: Boolean = false, val focusRequests: Int = 0) {
    fun opened() = SearchOverlay(true, focusRequests + 1)

    /** Blur closes the overlay only while its field is empty. */
    fun blurred(textEmpty: Boolean) = if (textEmpty) copy(open = false) else this

    /** Only the icon header has an overlay; once the field fits (or nothing does) a shrink must not bring it back. */
    fun afterHeader(search: HeaderSearch) = if (search == HeaderSearch.Icon) this else SearchOverlay()
}
