package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.ImportBatchSummary
import com.retro99.books.ui.list.ImportedBookToOpen
import com.retro99.translations.StringRes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import resources.translations.*

/**
 * Redesign A6 round 1: what an import says is said on the page, in words (rule 5: no snackbars), because the page
 * is drawn before the Library's snackbar host. Errors are problems, results are results, each has Dismiss, and
 * the words clear when the page is left or a new import starts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2800dp-port-xxhdpi")
class AddBooksPageMessagesTest {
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

    private val intents = mutableListOf<BooksListIntent>()
    private var cloudOpened = 0
    private var state by mutableStateOf(BooksListViewState(isLoading = false))
    private var pageShown by mutableStateOf(true)
    private var pageStillOpen = false
    private lateinit var focusManager: FocusManager

    private fun show(initial: BooksListViewState) {
        state = initial
        compose.setContent {
            ParrotTheme {
                focusManager = LocalFocusManager.current
                if (pageShown) BooksListScreenContent(
                    viewState = state,
                    searchFieldState = TextFieldState(),
                    intentDispatcher = IntentDispatcher { intents += it },
                    addBooksPage = true,
                    keepNoticeOnLeave = { pageStillOpen },
                    onNavigateToParrotCloud = { cloudOpened++ },
                )
            }
        }
    }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun `a refused link or empty text is said on the page and dismissed there`() {
        show(BooksListViewState(isLoading = false, importRefusal = StringRes.read_text_empty))
        compose.onNode(hasText("There was no text to read.")).assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        assertTrue("dismissing sent $intents", BooksListIntent.OnImportRefusalSnackbarDismissed in intents)
    }

    @Test
    fun `a failed single file says why and is a problem the screen reader announces`() {
        show(BooksListViewState(isLoading = false, importRefusal = StringRes.books_import_failure_generic))
        compose.onNode(hasText("This file could not be added", substring = true).and(polite)).assertIsDisplayed()
    }

    @Test
    fun `a book that was already there is a plain note not a problem`() {
        show(BooksListViewState(isLoading = false, importRefusal = StringRes.books_import_already_on_shelf))
        compose.onNode(hasText("This book is already in your library")).assertIsDisplayed()
        compose.onAllNodesWithText("This book is already in your library").assertCountEquals(1)
        compose.onNode(hasText("This book is already in your library").and(polite)).assertDoesNotExist()
    }

    @Test
    fun `a batch that lost a file says which and why and clears with Dismiss`() {
        show(BooksListViewState(isLoading = false, importSummary = ImportBatchSummary(1, 0, listOf("a.epub" to StringRes.books_import_failure_generic))))
        compose.onNode(hasText("1 book added.", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("1 could not be added", substring = true)).assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        assertTrue("dismissing sent $intents", BooksListIntent.OnImportSummaryDismissed in intents)
    }

    @Test
    fun `a batch that all went in is a result with Dismiss`() {
        show(BooksListViewState(isLoading = false, importSummary = ImportBatchSummary(2, 0, emptyList())))
        compose.onNode(hasText("2 books added.")).assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        assertTrue("dismissing sent $intents", BooksListIntent.OnImportSummaryDismissed in intents)
    }

    @Test
    fun `the cloud backup message is said on the page with its View action`() {
        show(BooksListViewState(isLoading = false, cloudBackupSnackbarBookCount = 2))
        compose.onNode(hasText("Adding 2 books to Parrot Cloud")).assertIsDisplayed()
        compose.onNodeWithText("View").performClick()
        assertEquals(1, cloudOpened)
        assertTrue("opening it sent $intents", BooksListIntent.OnCloudBackupSnackbarDismissed in intents)
    }

    @Test
    fun `leaving the page clears what it said`() {
        show(BooksListViewState(isLoading = false, importRefusal = StringRes.read_text_empty, importSummary = ImportBatchSummary(1, 0, emptyList())))
        compose.onNode(hasText("There was no text to read.")).assertIsDisplayed()
        pageShown = false
        compose.waitForIdle()
        assertTrue("leaving sent $intents", BooksListIntent.OnImportRefusalSnackbarDismissed in intents && BooksListIntent.OnImportSummaryDismissed in intents)
    }

    @Test
    fun `leaving under a child page keeps what the page said`() {
        pageStillOpen = true
        show(BooksListViewState(isLoading = false, importRefusal = StringRes.read_text_empty))
        pageShown = false
        compose.waitForIdle()
        assertTrue("a push cleared $intents", intents.none { it == BooksListIntent.OnImportRefusalSnackbarDismissed || it == BooksListIntent.OnImportSummaryDismissed })
    }

    @Test
    fun `opening Add books focuses nothing so no keyboard comes up`() {
        show(BooksListViewState(isLoading = false))
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onAllNodes(androidx.compose.ui.test.isFocused()).assertCountEquals(0)
    }

    @Test
    fun `a refused read keeps what was typed`() {
        show(BooksListViewState(isLoading = false))
        compose.onNodeWithText("Paste text").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("The harbour was quiet that morning.")
        compose.onNodeWithText("Read").performClick()
        assertTrue("Read sent $intents", intents.any { it is BooksListIntent.OnReadText })
        state = state.copy(importRefusal = StringRes.read_link_unsupported_here)
        compose.waitForIdle()
        compose.onNodeWithText("Paste text").performClick()
        compose.onNode(hasSetTextAction()).assert(hasText("The harbour was quiet that morning."))
    }

    @Test
    fun `a read that went in clears the field`() {
        show(BooksListViewState(isLoading = false))
        compose.onNodeWithText("Paste text").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("The harbour was quiet that morning.")
        compose.onNodeWithText("Read").performClick()
        state = state.copy(importedBookToOpen = ImportedBookToOpen("b1", BookType.EBOOK))
        compose.waitForIdle()
        compose.onNodeWithText("Paste text").performClick()
        compose.onNode(hasSetTextAction()).assert(hasText("The harbour was quiet that morning.").not())
    }
}
