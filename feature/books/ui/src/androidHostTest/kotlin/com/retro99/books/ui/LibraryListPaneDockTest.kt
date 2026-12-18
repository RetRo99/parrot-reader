package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ListDetailPanes
import com.retro99.base.ui.compose.LocalListPaneChromeInFrame
import com.retro99.base.ui.compose.LocalWebPointerLayout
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

/** QA-BUG-0831: beside a book on the wide web, the list pane leaves search and Add to the site header; on a tablet it keeps its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class LibraryListPaneDockTest {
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

    /** [header]: web's site header is on screen (it provides [LocalListPaneChromeInFrame]); [web]: the last pointer was a mouse. */
    private fun show(header: Boolean, web: Boolean) = compose.setContent {
        ParrotTheme {
            CompositionLocalProvider(LocalWebPointerLayout provides web, LocalListPaneChromeInFrame provides header) {
                ListDetailPanes(list = { Library() }, page = { Box(Modifier.fillMaxSize()) })
            }
        }
    }

    private fun assertDock(count: Int) {
        compose.onAllNodesWithContentDescription("Add books").assertCountEquals(count)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(count)
    }

    @Composable
    private fun Library() = BooksListScreenContent(
        viewState = BooksListViewState(books = listOf(BooksScreenshotTest.book), viewMode = BookListViewMode.LIST, isLoading = false),
        searchFieldState = TextFieldState(),
        intentDispatcher = IntentDispatcher {},
    )

    @Test
    fun webListPaneDrawsNoSearchOrAdd() {
        show(header = true, web = true)
        assertDock(0)
    }

    @Test
    fun theListPaneDrawsNoSearchOrAddWhileTheHeaderHasThemEvenWithTouchAsTheLastPointer() {
        show(header = true, web = false)
        assertDock(0)
    }

    @Test
    fun tabletListPaneKeepsItsSearchAndAdd() {
        show(header = false, web = false)
        assertDock(1)
    }
}
