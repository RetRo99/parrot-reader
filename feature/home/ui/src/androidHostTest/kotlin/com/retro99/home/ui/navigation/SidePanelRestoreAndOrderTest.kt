package com.retro99.home.ui.navigation

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.entryProvider
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
 * A10 round 2: a side panel survives rotation and process death (the saved stack), and the two
 * panes read in order for TalkBack: the list first, then the page, each pane's title a heading.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class SidePanelRestoreAndOrderTest {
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

    @Test
    fun aRestoredListPlusOpenPageIsTheSameTwoPaneSceneAndOneBackClosesIt() {
        lateinit var holder: HomeNavigationStateHolder
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            holder = rememberHomeNavigationState(startTab = HomeTab.Library, rootBackPolicy = HomeRootBackPolicy.ReturnToStartTab)
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    HomeTabNavDisplay(
                        navigationState = holder,
                        onBack = {},
                        entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                            entry<HomeDestination.BooksList> { Text("list", Modifier.testTag("list")) }
                            entry<HomeDestination.BookDetail> { Text("page", Modifier.testTag("page")) }
                        },
                    )
                }
            }
        }
        compose.runOnIdle { holder.navigateTo(book) }
        compose.waitForIdle()
        compose.onNodeWithTag("list").assertIsDisplayed()
        compose.onNodeWithTag("page").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.runOnIdle {
            assertEquals(listOf(HomeDestination.BooksList, book), holder.currentBackStack.toList())
            assertEquals(SidePanel(HomeDestination.BooksList, book), ListDetail.panel(holder.currentBackStack.toList(), twoPane = true))
        }
        compose.onNodeWithTag("list").assertIsDisplayed()
        compose.onNodeWithTag("page").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(holder.goBack())
            assertNull(ListDetail.panel(holder.currentBackStack.toList(), twoPane = true))
            assertEquals(HomeDestination.BooksList, holder.currentDestination)
        }
    }

    @Test
    fun theListPaneComesBeforeThePagePaneAndEachTitleIsAHeading() {
        val navigationState = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = androidx.compose.runtime.mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { tab ->
                (if (tab == HomeTab.Library) listOf(HomeDestination.BooksList, book) else listOf(tab.startDestination))
                    .let { androidx.compose.runtime.snapshots.SnapshotStateList<HomeDestination>().apply { addAll(it) } }
            },
        )
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    HomeTabNavDisplay(
                        navigationState = navigationState,
                        onBack = {},
                        entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                            entry<HomeDestination.BooksList> { Text("Library title", Modifier.semantics { heading() }) }
                            entry<HomeDestination.BookDetail> { Text("Book title", Modifier.semantics { heading() }) }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        val headings = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertEquals(listOf("Library title", "Book title"), headings.map { it.config[SemanticsProperties.Text].joinToString { t -> t.text } })
        assertTrue(headings[0].boundsInRoot.right <= headings[1].boundsInRoot.left)
    }
}
