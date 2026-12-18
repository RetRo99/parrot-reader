package com.retro99.home.ui.navigation

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.entryProvider
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * iPhone rotation and web resizing change the width class without recreating anything
 * (Android recreates the activity instead). Crossing 600 dp must only rearrange the shell:
 * the tabs' ViewModels, their state and their running work stay (review 2026-10-15, 3.1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeShellWidthSwitchTest {
    // A library module has no manifest entry for ComponentActivity; register it before the compose rule starts it.
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private class WorkViewModel : ViewModel() {
        var importedBooks = 0
        var cleared = false
        val importJob = viewModelScope.launch { awaitCancellation() }
        override fun onCleared() {
            cleared = true
        }
    }

    @Test
    fun crossingTheWideLineKeepsTabViewModelsAndTheirWork() {
        var widthClass by mutableStateOf(WindowWidthClass.Compact)
        val created = mutableListOf<WorkViewModel>()
        val navigationState = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
        )
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides widthClass) {
                    HomeShell(
                        currentTab = HomeTab.Library,
                        onTabSelected = {},
                        showBottomBar = true,
                        showNavigationBar = true,
                        snackbarHost = {},
                        miniPlayer = {},
                    ) { padding ->
                        HomeTabNavDisplay(
                            navigationState = navigationState,
                            onBack = {},
                            modifier = Modifier.padding(padding),
                            entryProvider = entryProvider(fallback = { NavEntry(it) {} }) {
                                entry<HomeDestination.BooksList> { viewModel { WorkViewModel().also(created::add) } }
                            },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val books = created.single()
        books.importedBooks = 3

        // Narrow to wide and back, through both wide classes.
        for (next in listOf(WindowWidthClass.Medium, WindowWidthClass.Compact, WindowWidthClass.Expanded, WindowWidthClass.Compact)) {
            widthClass = next
            compose.waitForIdle()
            assertEquals("a second ViewModel was made at $next", 1, created.size)
            assertFalse("cleared at $next", books.cleared)
            assertTrue("work cancelled at $next", books.importJob.isActive)
            assertEquals(3, books.importedBooks)
        }
    }
}
