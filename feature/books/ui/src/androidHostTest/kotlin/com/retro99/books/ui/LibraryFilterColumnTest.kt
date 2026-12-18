package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.performClick
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.list.BooksListIntent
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

/**
 * Wide web (1024 and wider): the filter column's shelf rows open the shelf actions on right-click
 * and long-press, as the shelf chips do, and its Tags picker sets the tag filter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-land-mdpi")
class LibraryFilterColumnTest {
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

    private val book = BooksScreenshotTest.book
    private val intents = mutableListOf<BooksListIntent>()

    private var state by mutableStateOf(
        BooksListViewState(
            books = listOf(book),
            isLoading = false,
            shelves = listOf(UserShelf("s1", "Shelf One", listOf(book.uuid))),
            bookTags = mapOf(book.uuid to listOf("cosy")),
        ),
    )

    private fun showColumn() {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(
                    LocalWindowWidthClass provides WindowWidthClass.Expanded,
                    LocalWebPointerLayout provides true,
                ) {
                    BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher { intents += it })
                }
            }
        }
    }

    @Test
    fun rightClickOnShelfRowOpensShelfActions() {
        showColumn()
        compose.onNodeWithText("Shelf One").performMouseInput { rightClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Rename").assertIsDisplayed()
        compose.onNodeWithText("Delete shelf", substring = true).assertIsDisplayed()
    }

    @Test
    fun longPressOnShelfRowOpensShelfActions() {
        showColumn()
        compose.onNodeWithText("Shelf One").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Rename").assertIsDisplayed()
    }

    @Test
    fun reorderingFromTheFirstShelfKeepsTheDialogOpenAfterLibraryUpdates() {
        val first = state.shelves.single()
        val second = UserShelf("s2", "Shelf Two", emptyList())
        state = state.copy(shelves = listOf(first, second))
        showColumn()
        compose.onNodeWithText("Shelf One").performMouseInput { rightClick() }
        compose.onNodeWithText("Reorder shelves").performClick()
        compose.onNode(hasContentDescription("Move up") and isEnabled()).performClick()

        compose.runOnIdle { state = state.copy(shelves = listOf(second, first)) }
        compose.onNodeWithText("Done").assertIsDisplayed()
        compose.onNode(hasContentDescription("Move up") and isEnabled()).performClick()
        compose.runOnIdle {
            val orders = intents.filterIsInstance<BooksListIntent.OnReorderShelves>().map { it.shelfIds }
            check(orders == listOf(listOf(second.id, first.id), listOf(first.id, second.id))) { orders }
        }
    }

    @Test
    fun importConsentNamesTheBookAndOffersUploadOnlyAfterAttestation() {
        state = state.copy(pendingAutoBackupBookUuid = book.uuid, pendingAutoBackupMediaType = "application/epub+zip")
        showColumn()

        compose.onNodeWithText("Upload this book to Parrot Cloud?").assertIsDisplayed()
        compose.onNodeWithText("Confirm that you have permission to upload “${book.title}”", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Turn on").assertDoesNotExist()
        compose.onNodeWithText("Upload book").assertIsNotEnabled()

        compose.runOnIdle { state = state.copy(importBackupRightsAttested = true) }
        compose.onNodeWithText("Upload book").performClick()
        compose.runOnIdle { check(BooksListIntent.OnImportBackupConfirmed in intents) }
    }

    @Test
    fun tagsPickerSetsAndClearsTheTagFilter() {
        showColumn()
        compose.onNodeWithText("cosy").performClick()
        state = state.copy(filterState = state.filterState.copy(tag = "cosy"))
        compose.onNode(hasText("All") and hasAnySibling(hasText("cosy"))).performClick()
        assert(intents.filterIsInstance<BooksListIntent.OnTagFilterSelected>().map { it.tag } == listOf("cosy", null)) { intents.toString() }
    }
}
