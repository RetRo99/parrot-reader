package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ListDetailPanes
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.BookListViewMode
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

/** dfix-sideways kept the list pane of a split lean; the phone-upright header and status line (dfix-library) must not reach it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class LibraryListPaneChromeTest {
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

    @Test
    fun theListPaneOfASplitHasNoPhoneHeaderStatusLineOrSortAndFilterChip() {
        compose.setContent {
            ParrotTheme {
                ListDetailPanes(
                    list = {
                        BooksListScreenContent(
                            viewState = BooksListViewState(books = listOf(BooksScreenshotTest.book), viewMode = BookListViewMode.LIST, isLoading = false),
                            searchFieldState = TextFieldState(),
                            intentDispatcher = IntentDispatcher {},
                        )
                    },
                    page = { Box(Modifier.fillMaxSize()) },
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Library").assertCountEquals(0)
        compose.onAllNodesWithText("Sort & filter").assertCountEquals(0)
        compose.onAllNodesWithText("Sorted by", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Sort & filter", substring = true).assertCountEquals(1)
    }
}
