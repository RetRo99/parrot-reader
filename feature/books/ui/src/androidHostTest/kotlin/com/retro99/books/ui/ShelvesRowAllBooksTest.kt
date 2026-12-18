package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import androidx.compose.runtime.CompositionLocalProvider
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "All books" in the shelf chips shows only once a shelf exists; "New shelf" always shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class ShelvesRowAllBooksTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private var state by mutableStateOf(BooksListViewState(books = listOf(BooksScreenshotTest.book), isLoading = false))

    @Test
    fun allBooksShowsOnlyOnceAShelfExists() {
        compose.setContent {
            ParrotTheme {
                // Compact's rule is the opposite, in PhoneLibraryScreenTest.
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
                }
            }
        }
        compose.onAllNodesWithText("All books").assertCountEquals(0)
        compose.onNodeWithText("New shelf").assertExists()
        state = state.copy(shelves = listOf(UserShelf("s1", "Shelf One", emptyList())))
        compose.waitForIdle()
        compose.onNodeWithText("All books").assertIsSelected()
    }
}
