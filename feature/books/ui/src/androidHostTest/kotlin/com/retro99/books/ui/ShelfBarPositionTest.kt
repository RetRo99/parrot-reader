package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.BookListViewMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

/** Wide windows: switching list and grid leaves the shelf bar where it is, under the pointer, scrolled or not. */
@RunWith(RobolectricTestRunner::class)
// 420 dpi: 40 dp is an odd 105 px, so a half-pixel split shows up as a 1 px move.
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-land-420dpi")
class ShelfBarPositionTest {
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

    private var state by mutableStateOf(BooksListViewState())

    private fun show(bookCount: Int, viewMode: BookListViewMode = BookListViewMode.LIST) {
        state = BooksListViewState(
            books = List(bookCount) { BooksScreenshotTest.book.copy(uuid = "book-$it", title = "Book $it") },
            viewMode = viewMode,
            isLoading = false,
        )
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    BooksListScreenContent(
                        viewState = state,
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher { intent ->
                            if (intent is BooksListIntent.OnViewModeChanged) state = state.copy(viewMode = intent.viewMode)
                        },
                    )
                }
            }
        }
    }

    private fun bar() = listOf("List", "Grid").map { compose.onNodeWithContentDescription(it).getBoundsInRoot() } +
        compose.onNodeWithText("On your shelf").getBoundsInRoot()

    private fun assertSwitchingKeeps(bar: List<DpRect>) {
        val start = state.viewMode
        for (mode in listOf(BookListViewMode.LIST, BookListViewMode.GRID).filter { it != start } + listOfNotNull(start)) {
            compose.onNodeWithContentDescription(if (mode == BookListViewMode.GRID) "Grid" else "List").performClick()
            compose.waitForIdle()
            assertEquals(mode, state.viewMode)
            assertEquals(bar, bar())
        }
    }

    @Test
    fun switchingViewsKeepsTheShelfBarInPlace() {
        show(bookCount = 1)
        assertSwitchingKeeps(bar())
    }

    @Test
    fun switchingViewsKeepsTheShelfBarInPlaceWhenScrolled() = assertKeptWhenScrolled(BookListViewMode.LIST)

    // Opening in grid once left the list's "back to the top" scroll waiting for its first layout.
    @Test
    fun switchingViewsKeepsTheShelfBarInPlaceWhenScrolledInGridFirst() = assertKeptWhenScrolled(BookListViewMode.GRID)

    private fun assertKeptWhenScrolled(viewMode: BookListViewMode) {
        show(bookCount = 40, viewMode = viewMode)
        val atTop = bar()
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10f) }
        compose.waitForIdle()
        val scrolled = bar()
        assertNotEquals(atTop, scrolled)
        assertSwitchingKeeps(scrolled)
    }
}
