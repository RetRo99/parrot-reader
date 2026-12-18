package com.retro99.books.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import androidx.compose.runtime.CompositionLocalProvider
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.BookProgressInfoUiModel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.content.ComponentName
import androidx.activity.ComponentActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What TalkBack gets from the Library: rows, cover cards and the shelf header. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryAccessibilityTest {
    // Library modules have no manifest entry for ComponentActivity: register it before the rule starts it.
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private val book = BooksScreenshotTest.book

    private fun show(viewMode: BookListViewMode, book: BookUiModel = this.book, width: WindowWidthClass = WindowWidthClass.Compact) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            CompositionLocalProvider(LocalWindowWidthClass provides width) { BooksListScreenContent(
                viewState = BooksListViewState(
                    books = listOf(book),
                    viewMode = viewMode,
                    isLoading = false,
                    bookProgressInfo = mapOf(
                        book.uuid to BookProgressInfoUiModel(book.uuid, 0.42, null, hasAnyCached = true),
                    ),
                ),
                searchFieldState = TextFieldState(),
                intentDispatcher = IntentDispatcher {},
            ) }
        }
    }

    @Test
    fun rowReadsTheTitleOnceNotAgainForTheCover() {
        show(BookListViewMode.LIST)
        rule.onAllNodes(hasContentDescription(book.title), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun coverCardReadsTheTitleOnceAndThePercentage() {
        show(BookListViewMode.GRID)
        rule.onAllNodes(hasContentDescription(book.title), useUnmergedTree = true).assertCountEquals(0)
        // The percentage is text beside the title: a description would replace the title as the name.
        rule.onAllNodes(hasText(book.title) and hasText("42 percent")).assertCountEquals(1)
        rule.onAllNodes(hasContentDescription("42 percent")).assertCountEquals(0)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun rowReadsItsPercentageOnceAsText() {
        show(BookListViewMode.LIST)
        rule.onAllNodes(hasText(book.title) and hasText("42%")).assertCountEquals(1)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun titlesAreHeadings() {
        show(BookListViewMode.LIST, width = WindowWidthClass.Expanded)
        rule.onAllNodes(isHeading() and hasText("Library")).assertCountEquals(1)
        rule.onAllNodes(isHeading() and hasText("On your shelf")).assertCountEquals(1)
    }

    @Test
    fun viewModeSaysWhichIsSelected() {
        show(BookListViewMode.GRID)
        rule.onNodeWithContentDescription("Sort & filter").performClick()
        rule.onNodeWithText("Grid").performScrollTo().assertIsSelected().assert(hasRole(Role.RadioButton))
        rule.onNodeWithText("List").assertIsNotSelected().assert(hasRole(Role.RadioButton))
    }

    @Test
    fun downloadedCoverSaysAvailableOffline() {
        // A Parrot Cloud book with a copy on this device carries the badge.
        show(BookListViewMode.GRID, book.copy(home = BookHome.ParrotCloud))
        rule.onNodeWithContentDescription("Available offline").assertExists()
    }

    @Test
    fun sortAndFilterChipsHaveRoles() {
        show(BookListViewMode.LIST, width = WindowWidthClass.Expanded)
        rule.onNodeWithContentDescription("Sort, currently", substring = true)
            .assert(hasRole(Role.DropdownList))
        rule.onNodeWithContentDescription("Filters, none active").assert(hasRole(Role.Button))
    }
}

internal fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
