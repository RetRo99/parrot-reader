package com.retro99.home.ui.navigation

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.retro99.base.ui.compose.LocalListPaneSelection
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The side panel is a scene: only a window with two panes gets it. On a phone, in one pane, the
 * stack is shown exactly as before A10 (the default scene of the top page: same scene keys,
 * transitions and predictive back). Crossing the two-pane line with a page open keeps the page's state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class ListDetailSceneTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val book = HomeDestination.BookDetail("server", "book")

    private fun entry(destination: HomeDestination) = NavEntry(
        key = destination,
        metadata = mapOf(HOME_DESTINATION_KEY to destination),
    ) {}

    private fun sceneFor(twoPane: Boolean, stack: List<HomeDestination>): Scene<HomeDestination> {
        lateinit var scene: Scene<HomeDestination>
        compose.setContent {
            val state = rememberSceneState(
                entries = stack.map(::entry),
                sceneStrategies = listOf(ListDetailSceneStrategy(twoPane)),
                onBack = {},
            )
            scene = state.currentScene
        }
        compose.waitForIdle()
        return scene
    }

    @Test
    fun onePaneShowsOnlyThePageSceneOfThePage() {
        val scene = sceneFor(twoPane = false, stack = listOf(HomeDestination.BooksList, book))
        assertEquals("one pane: a scene of the page alone", listOf<Any?>(book), scene.entries.map { it.metadata[HOME_DESTINATION_KEY] })
        assertEquals(entry(book).contentKey, scene.key)
    }

    @Test
    fun onePaneYouSettingsStaysTheDefaultScene() {
        val scene = sceneFor(twoPane = false, stack = listOf(HomeDestination.You, HomeDestination.Statistics))
        assertEquals(listOf<Any?>(HomeDestination.Statistics), scene.entries.map { it.metadata[HOME_DESTINATION_KEY] })
    }

    @Test
    fun twoPanesShowTheListAndThePageInOneScene() {
        val scene = sceneFor(twoPane = true, stack = listOf(HomeDestination.BooksList, book))
        assertEquals(listOf<Any?>(HomeDestination.BooksList, book), scene.entries.map { it.metadata[HOME_DESTINATION_KEY] })
        assertNotEquals(entry(book).contentKey, scene.key)
    }

    @Test
    fun twoPanesWithNoPanelPageStayTheDefaultScene() {
        val scene = sceneFor(twoPane = true, stack = listOf(HomeDestination.BooksList))
        assertEquals(listOf<Any?>(HomeDestination.BooksList), scene.entries.map { it.metadata[HOME_DESTINATION_KEY] })
    }

    @Test
    fun aPageOpenBesideItsListKeepsItsStateWhenTheWindowNarrowsAndWidens() {
        var widthClass by mutableStateOf(WindowWidthClass.Expanded)
        val navigationState = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { tab ->
                (if (tab == HomeTab.Library) listOf(HomeDestination.BooksList, book) else listOf(tab.startDestination)).toMutableStateList()
            },
        )
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides widthClass) {
                    HomeTabNavDisplay(
                        navigationState = navigationState,
                        onBack = {},
                        entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                            entry<HomeDestination.BooksList> { Text("list", Modifier.testTag("list")) }
                            entry<HomeDestination.BookDetail> {
                                var taps by remember { mutableIntStateOf(0) }
                                Text("taps $taps", Modifier.testTag("page").clickable { taps++ })
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("list").assertTextEquals("list")
        compose.onNodeWithTag("page").performClick()
        compose.onNodeWithTag("page").assertTextEquals("taps 1")

        for (next in listOf(WindowWidthClass.Compact, WindowWidthClass.Expanded, WindowWidthClass.Medium, WindowWidthClass.Expanded)) {
            widthClass = next
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2000)
            compose.onNodeWithTag("page").assertTextEquals("taps 1")
        }
    }

    @Test
    fun addBooksReplacesTheListWithoutAnOverlappingFade() {
        val navigationState = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { tab -> listOf(tab.startDestination).toMutableStateList() },
        )
        var listIsComposed = false
        var pageIsComposed = false
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
                    HomeTabNavDisplay(
                        navigationState = navigationState,
                        onBack = {},
                        entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                            entry<HomeDestination.BooksList> {
                                DisposableEffect(Unit) {
                                    listIsComposed = true
                                    onDispose { listIsComposed = false }
                                }
                                Text("Library")
                            }
                            entry<HomeDestination.AddBooks> {
                                DisposableEffect(Unit) {
                                    pageIsComposed = true
                                    onDispose { pageIsComposed = false }
                                }
                                Text("Add books", Modifier.testTag("add-books"))
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            navigationState.navigateTo(HomeDestination.AddBooks)
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeUntil(timeoutMillis = 300) { pageIsComposed }
        // The page's scale-in lasts a few frames (QA-BUG-3005); the list is only dropped when it is done, never faded.
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag("add-books").assertExists()
        compose.runOnIdle { assertFalse(listIsComposed) }
    }

    private fun listPaneSelection(widthClass: WindowWidthClass): String {
        val navigationState = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { tab ->
                (if (tab == HomeTab.Library) listOf(HomeDestination.BooksList, book) else listOf(tab.startDestination)).toMutableStateList()
            },
        )
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides widthClass) {
                    HomeTabNavDisplay(
                        navigationState = navigationState,
                        onBack = {},
                        entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                            entry<HomeDestination.BooksList> { Text("open ${LocalListPaneSelection.current}", Modifier.testTag("list")) }
                            entry<HomeDestination.BookDetail> { Text("page", Modifier.testTag("page")) }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        return compose.onNodeWithTag("list").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
    }

    @Test
    fun theListPaneKnowsWhichBookIsOpenBesideIt() {
        assertEquals("open book", listPaneSelection(WindowWidthClass.Expanded))
    }

    // QA-BUG-3005: NavDisplay drops its finished scenes only when the scene transition stops running. A page that
    // replaces the list with a transition that never runs leaves its scene behind, and a later list-detail scene
    // can tie its z index and lose the list pane (seen on web). The transition must really run, with nothing visible.
    @Test
    fun addBooksRunsTheSceneTransitionSoNavDisplayDropsItsScene() {
        var ran = false
        val navigationState = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { tab -> listOf(tab.startDestination).toMutableStateList() },
        )
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    HomeTabNavDisplay(
                        navigationState = navigationState,
                        onBack = {},
                        entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                            entry<HomeDestination.BooksList> { Text("list", Modifier.testTag("list")) }
                            entry<HomeDestination.AddBooks> {
                                val scenes = LocalNavAnimatedContentScope.current.transition.parentTransition
                                LaunchedEffect(scenes) { snapshotFlow { scenes?.isRunning }.collect { if (it == true) ran = true } }
                                Text("add", Modifier.testTag("add"))
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { navigationState.navigateTo(HomeDestination.AddBooks); Snapshot.sendApplyNotifications() }
        repeat(120) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag("add").assertExists()
        assertTrue("the scene transition to Add books never ran", ran)
    }

    @Test
    fun theListPaneShowsTheLibraryAfterAVisitToAddBooks() = checkListPaneAfterAVisitToAddBooks(compose)
}
