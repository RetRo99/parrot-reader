package com.retro99.home.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.entryProvider
import android.content.ComponentName
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * QA-BUG-3005: list, Add books opened and left, then a book, on a wide window: the library list must be shown in the
 * list pane. NavDisplay breaks z-index ties between a finished scene and the new one by hash order, so several book
 * ids are tried; a page that is not left behind in NavDisplay's bookkeeping passes for every one.
 */
internal fun checkListPaneAfterAVisitToAddBooks(compose: ComposeContentTestRule) {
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
                        entry<HomeDestination.AddBooks> { Text("add", Modifier.testTag("add")) }
                        entry<HomeDestination.BookDetail> { Text("page", Modifier.testTag("page")) }
                    },
                )
            }
        }
    }
    compose.waitForIdle()
    compose.mainClock.autoAdvance = false
    fun settle() = repeat(120) { compose.mainClock.advanceTimeByFrame() }
    compose.runOnUiThread { navigationState.navigateTo(HomeDestination.AddBooks); Snapshot.sendApplyNotifications() }
    settle()
    compose.onNodeWithTag("add").assertExists()
    compose.runOnUiThread { navigationState.goBack(); Snapshot.sendApplyNotifications() }
    settle()
    compose.onNodeWithTag("list").assertExists()
    for (id in 1..12) {
        compose.runOnUiThread {
            navigationState.navigateTo(HomeDestination.BookDetail("server", "book$id")); Snapshot.sendApplyNotifications()
        }
        settle()
        compose.onNodeWithTag("page").assertExists()
        compose.onNodeWithTag("list").assertIsDisplayed().assertTextEquals("list")
        compose.runOnUiThread { navigationState.goBack(); Snapshot.sendApplyNotifications() }
        settle()
    }
}

/** With the system's animations off (animator duration scale 0, "Remove animations") every animation ends at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h800dp")
class ListPaneWithoutAnimationsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>(
        effectContext = object : MotionDurationScale {
            override val scaleFactor: Float = 0f
        },
    )

    @Test
    fun theListPaneShowsTheLibraryAfterAVisitToAddBooksWithoutAnimations() = checkListPaneAfterAVisitToAddBooks(compose)
}
