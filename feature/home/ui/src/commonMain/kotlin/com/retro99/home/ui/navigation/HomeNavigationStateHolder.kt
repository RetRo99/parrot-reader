package com.retro99.home.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.retro99.base.server.LOCAL_SERVER_ID
import androidx.compose.runtime.toMutableStateList
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Creates and remembers a [HomeNavigationStateHolder] that persists navigation state
 * across configuration changes and process death.
 *
 * This uses [rememberSaveable] with custom serialization for each tab's back stack,
 * which automatically handles state persistence through Android's saved instance state mechanism.
 *
 * @param startTab The default tab to show when the app starts fresh.
 * @return A [HomeNavigationStateHolder] that manages multiple back stacks.
 */
@Composable
fun rememberHomeNavigationState(
    startTab: HomeTab = HomeTab.DEFAULT,
    rootBackPolicy: HomeRootBackPolicy = platformHomeRootBackPolicy(),
): HomeNavigationStateHolder {
    // Remember the current tab, persisted across process death. By name: a state saved by an older
    // version (Books, Notes, ...) still reads back, as the tab that now holds it.
    val currentTab = rememberSaveable(saver = HomeTabSaver) { mutableStateOf(startTab) }
    val entryStateGeneration = rememberSaveable { mutableStateOf(0) }
    val addBooksVisitGeneration = rememberSaveable { mutableStateOf(0) }

    // One back stack per tab. Each is saved under its own key: the stacks an older version saved
    // (five, by position) are never read back into these four.
    val backStacks: Map<HomeTab, SnapshotStateList<HomeDestination>> = HomeTab.entries.associateWith { tab ->
        rememberSaveableBackStack(tab.startDestination, key = "home4:${tab.name}")
    }

    return remember(startTab, rootBackPolicy) {
        HomeNavigationStateHolder(
            startTab = startTab,
            currentTabState = currentTab,
            backStacks = backStacks,
            rootBackPolicy = rootBackPolicy,
            entryStateGenerationState = entryStateGeneration,
            addBooksVisitGenerationState = addBooksVisitGeneration,
        )
    }
}

/**
 * Creates a saveable back stack for a single tab.
 * Uses kotlinx.serialization to persist the back stack across process death.
 */
@Composable
private fun rememberSaveableBackStack(
    startDestination: HomeDestination,
    key: String,
): SnapshotStateList<HomeDestination> {
    return rememberSaveable(
        saver = HomeDestinationListSaver,
        key = key,
    ) {
        mutableListOf(startDestination).toMutableStateList()
    }
}

/**
 * State holder for home navigation with multiple back stacks.
 *
 * This class manages navigation state using [SnapshotStateList] for each tab,
 * which automatically persists state across configuration changes and process death.
 *
 * @param startTab The default tab (used for "exit through home" pattern).
 * @param currentTabState The mutable state backing the current tab selection.
 * @param backStacks Map of back stacks, one for each tab.
 */
class HomeNavigationStateHolder(
    val startTab: HomeTab,
    private val currentTabState: MutableState<HomeTab>,
    val backStacks: Map<HomeTab, SnapshotStateList<HomeDestination>>,
    val rootBackPolicy: HomeRootBackPolicy = platformHomeRootBackPolicy(),
    private val entryStateGenerationState: MutableState<Int> = mutableStateOf(0),
    addBooksVisitGenerationState: MutableState<Int> = mutableStateOf(0),
) : NavKey {
    /** Gives even unchanged tab roots fresh entry state after changing profiles. */
    var entryStateGeneration by entryStateGenerationState
        private set

    private var addBooksVisitGeneration by addBooksVisitGenerationState

    /** A child page leaves this visit open. Changing tabs ends it even if the back stack is retained. */
    internal val activeAddBooksVisit: Int?
        get() = addBooksVisitGeneration.takeIf { HomeDestination.AddBooks in currentBackStack }

    /**
     * The currently selected tab.
     */
    var currentTab: HomeTab
        get() = currentTabState.value
        set(value) {
            if (value != currentTab && activeAddBooksVisit != null) addBooksVisitGeneration++
            currentTabState.value = value
        }

    /**
     * The back stack for the current tab.
     */
    val currentBackStack: SnapshotStateList<HomeDestination>
        get() = backStacks[currentTab] ?: error("No back stack for tab: $currentTab")

    /**
     * The current destination (top of the current tab's back stack).
     */
    val currentDestination: HomeDestination?
        get() = currentBackStack.lastOrNull()

    /** Shared by back handling and telemetry so they cannot disagree about the target. */
    val backDestination: HomeDestination?
        get() = when {
            currentBackStack.size > 1 -> currentBackStack[currentBackStack.lastIndex - 1]
            rootBackPolicy == HomeRootBackPolicy.ReturnToStartTab && currentTab != startTab ->
                backStacks[startTab]?.lastOrNull()
            else -> null
        }

    /**
     * Navigate to a destination within the current tab. A page already in the tab's stack (the
     * same book, the same series) is popped back to instead of opened a second time, so Back
     * never walks through repeats; [popToExisting] false always adds (the web, whose browser
     * history walks every page). A Reader always adds: two Readers of one book compare equal,
     * and popping back to the first would drop the pages opened from it (Positions). A catalogue
     * page with a route reference always adds too: references are unique only within one process
     * (the counter starts at r1 again after process death), so a restored page can share one with
     * a new place. [selectInPlace]: the destination was chosen in the list pane of a side panel.
     */
    fun navigateTo(destination: HomeDestination, popToExisting: Boolean = true, selectInPlace: Boolean = false) {
        val stack = currentBackStack
        // A book opened from the Add books page takes the page's place: Back goes to the Library, not back to the page.
        if (destination is HomeDestination.Reader && stack.size > 1 && stack.last() == HomeDestination.AddBooks) {
            replaceCurrent(destination)
            return
        }
        // A row chosen in the list pane replaces the page open beside it: one Back closes the panel.
        val opensBesideList = stack.size > 1 && ListDetail.panel(stack.take(1) + destination, twoPane = true) != null
        if (selectInPlace && opensBesideList && ListDetail.panel(stack, twoPane = true) != null && destination !in stack) {
            while (stack.size > 1) stack.removeLastOrNull()
            stack.push(destination)
            return
        }
        // Pages opened from a shelf visit belong above it, including a fresh Add books and its catalogue hub.
        val firstInVisit = stack.indexOfLast { it is HomeDestination.LibraryVisit }.coerceAtLeast(0)
        val detailsFromReader = destination is HomeDestination.BookDetail && currentDestination is HomeDestination.Reader
        // Read or Continue on the details page that the reader opened: back to that reader, not a second one (a Listen is a new reader).
        val openReader = (destination as? HomeDestination.Reader)?.let { want ->
            val top = stack.lastOrNull() as? HomeDestination.BookDetail
            val below = stack.getOrNull(stack.size - 2)
            (stack.size - 2).takeIf {
                popToExisting && !want.listenMode && !want.listenWithDeviceVoice && top != null &&
                    top.serverId == want.serverId && top.bookUuid == want.bookUuid &&
                    below.isReaderFor(want.serverId, want.bookUuid, want.bookType)
            }
        }
        val index = when {
            detailsFromReader -> -1
            openReader != null -> openReader
            popToExisting && !destination.alwaysAdds() -> (firstInVisit..stack.lastIndex).firstOrNull { stack[it] == destination } ?: -1
            else -> -1
        }
        if (index < 0) {
            stack.push(destination)
        } else {
            while (stack.size > index + 1) stack.removeLastOrNull()
        }
    }

    /**
     * Put [destination] in the place of the screen that is open: Back from it goes to where
     * that screen would have gone. A tab's root is never replaced.
     */
    fun replaceCurrent(destination: HomeDestination) {
        val stack = currentBackStack
        if (stack.size > 1) stack.removeLastOrNull()
        stack.push(destination)
    }

    /**
     * A source was added in the Connect a source flow: [destination] takes the place of the
     * flow's screens (or nothing when null), so Back goes to where the flow was opened from.
     */
    fun finishAddFlow(destination: HomeDestination?) {
        val stack = currentBackStack
        while (stack.size > 1 && stack.last().let { it is HomeDestination.AddCatalogue || it == HomeDestination.ConnectSource }) stack.removeLastOrNull()
        if (destination != null) stack.push(destination)
    }

    /**
     * A catalogue was removed: the pages opened from it are gone, so Add books (where the note about it is) takes their place,
     * and Back from it goes where it was opened from, or to the root when it was not open.
     */
    fun showAddBooksAfterRemoval() {
        val stack = currentBackStack
        if (HomeDestination.AddBooks in stack) {
            while (stack.last() != HomeDestination.AddBooks) stack.removeLastOrNull()
        } else {
            while (stack.size > 1) stack.removeLastOrNull()
            stack.push(HomeDestination.AddBooks)
        }
    }

    /** Shows [tab] at its root screen (a shelf or tag opened from book details). */
    fun showTabRoot(tab: HomeTab) {
        currentTab = tab
        val stack = backStacks[tab] ?: return
        while (stack.size > 1) stack.removeLastOrNull()
    }

    private val isBrowsingCatalogues: Boolean
        get() = when (currentDestination) {
            is HomeDestination.CataloguePublication, is HomeDestination.CatalogueBrowse, HomeDestination.CatalogueSources,
            HomeDestination.CatalogueDownloads, is HomeDestination.FreeBooksPreset -> true
            else -> false
        }

    fun visitLibraryFromCatalogue(): Boolean {
        if (!isBrowsingCatalogues) return false
        navigateTo(HomeDestination.LibraryVisit(), popToExisting = false)
        return true
    }

    /** The Library tab remains actionable on a catalogue page even when it sits on Library's stack. */
    val selectedNavigationTab: HomeTab?
        get() = when {
            isBrowsingCatalogues -> null
            currentDestination is HomeDestination.LibraryVisit -> HomeTab.Library
            else -> currentTab
        }

    /** Shows the Series list: a view of the Library, one page above its shelf. */
    fun openSeriesList() {
        showTabRoot(HomeTab.Library)
        navigateTo(HomeDestination.SeriesList)
    }

    private val scrollToTopRequests = mutableStateMapOf<HomeTab, Int>()

    /**
     * The user tapped the tab they are on: a deep page gives way to the tab's top screen, and the
     * top screen itself is asked to scroll to its top ([scrollToTopRequest]).
     */
    fun reselectTab() {
        if (currentBackStack.size > 1) {
            showTabRoot(currentTab)
        } else {
            scrollToTopRequests[currentTab] = scrollToTopRequest(currentTab) + 1
        }
    }

    /** Goes up each time [tab]'s top screen should scroll to its top; 0 until then. */
    fun scrollToTopRequest(tab: HomeTab): Int = scrollToTopRequests[tab] ?: 0

    /**
     * Removes from every tab the pages of this device's library books whose id is not in
     * [present], so no tab resumes on a dead page: deleted while the app ran, or while no one
     * watched (a stack restored after process death). The page on screen stays: its own screen
     * leaves. [includeVisible]: nothing on screen is leaving by itself yet (the first ids after a
     * start), so a page restored on a deleted book goes too; a stack left empty gets its tab root back.
     */
    fun dropLibraryPagesMissingFrom(present: Set<String>, includeVisible: Boolean = false) {
        backStacks.forEach { (tab, stack) ->
            val visible = stack.lastOrNull().takeIf { tab == currentTab && !includeVisible }
            stack.removeAll { page ->
                page !== visible && page.bookKey()?.let { (server, id) -> server == LOCAL_SERVER_ID && id !in present } == true
            }
            if (stack.isEmpty()) stack.add(tab.startDestination)
        }
    }

    /**
     * Switch to a different tab.
     */
    fun switchTab(tab: HomeTab) {
        currentTab = tab
    }

    /**
     * Handle back navigation.
     *
     * @return true if back was handled, false if the current root has no back destination.
     */
    fun goBack(): Boolean {
        val stack = currentBackStack
        return if (stack.size > 1) {
            // Pop the current tab's back stack
            stack.removeLastOrNull()
            true
        } else if (
            rootBackPolicy == HomeRootBackPolicy.ReturnToStartTab && currentTab != startTab
        ) {
            // If at the root of a non-default tab, switch to the default tab
            currentTab = startTab
            true
        } else {
            // This platform policy has no back action at the selected root.
            false
        }
    }

    /**
     * Navigate to a destination, replacing any existing destination of the same type.
     * Useful for deep links to avoid stacking multiple instances.
     */
    fun navigateToReplacing(destination: HomeDestination, tab: HomeTab = currentTab) {
        currentTab = tab
        val stack = backStacks[tab] ?: return

        // Remove any existing destination of the same type using KClass comparison
        val destinationClass = destination::class
        val toRemove = stack.filter { it::class == destinationClass }
        toRemove.forEach { stack.remove(it) }

        // Add the new destination
        stack.push(destination)
    }

    private fun SnapshotStateList<HomeDestination>.push(destination: HomeDestination) {
        if (destination == HomeDestination.AddBooks) addBooksVisitGeneration++
        add(destination)
    }

    /**
     * Reset all back stacks to their root destinations.
     * Used when switching user profiles to ensure a clean navigation state.
     */
    fun resetAllStacks() {
        entryStateGeneration += 1
        HomeTab.entries.forEach { tab ->
            val stack = backStacks[tab] ?: return@forEach
            stack.clear()
            stack.add(tab.startDestination)
        }
        currentTab = startTab
    }
}

/** Pages whose equality cannot be trusted across process death, or whose repeats must stack (see navigateTo). */
private fun HomeDestination.alwaysAdds(): Boolean = when (this) {
    is HomeDestination.Reader, is HomeDestination.CataloguePublication -> true
    is HomeDestination.CatalogueBrowse -> targetRef != null
    else -> false
}

/** The tab a saved value means: a tab, its name, or an old name; anything else opens the default tab. */
internal fun restoreSavedHomeTab(saved: Any?): HomeTab = when (saved) {
    is HomeTab -> saved
    is String -> homeTabFromSavedName(saved)
    else -> HomeTab.DEFAULT
}

/** Saves the selected tab by name; [restoreSavedHomeTab] reads every form an older version stored. */
private val HomeTabSaver = Saver<MutableState<HomeTab>, Any>(
    save = { it.value.name },
    restore = { mutableStateOf(restoreSavedHomeTab(it)) },
)

// Older stacks can include the audiobook start command, which now only exists in memory.
private val homeDestinationJson = Json { ignoreUnknownKeys = true }

/** Persists the back stack across process death. */
internal val HomeDestinationListSaver = Saver<SnapshotStateList<HomeDestination>, String>(
    save = { list ->
        homeDestinationJson.encodeToString(list.toList())
    },
    restore = { jsonString ->
        homeDestinationJson.decodeFromString<List<HomeDestination>>(jsonString).toMutableStateList()
    }
)
