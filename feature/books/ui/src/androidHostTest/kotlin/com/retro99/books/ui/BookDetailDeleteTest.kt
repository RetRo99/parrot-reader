package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.detail.BookDetailContent
import com.retro99.books.ui.detail.BookDetailIntent
import com.retro99.books.ui.detail.BookDetailViewState
import com.retro99.books.ui.detail.LibraryBookActions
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
import com.retro99.translations.StringRes
import resources.translations.book_detail_delete_failed
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The book page's own Delete (Library UX issue #4): one tap from the page, true words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookDetailDeleteTest {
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

    private val intents = mutableListOf<BookDetailIntent>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun show(state: BookDetailViewState, onEdit: (() -> Unit)? = null) = show({ state }, onEdit)

    private fun show(state: () -> BookDetailViewState, onEdit: (() -> Unit)? = null) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            BookDetailContent(state(), IntentDispatcher { intents += it }, onServers = {},
                bottomNavigationHeight = 0.dp, savedSummary = null, onSavedItems = {}, onEditDetails = onEdit)
        }
    }

    @Test
    fun failedDeleteShowsTheLocalizedSnackbarAndConsumesTheMessage() {
        show(sampleDetailState().copy(deleteLocalBookError = StringRes.book_detail_delete_failed))
        rule.onNodeWithText("Couldn't delete this book. Try again.").assertExists()
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        assertEquals(listOf<BookDetailIntent>(BookDetailIntent.OnDeleteLocalBookErrorShown), intents)
    }

    @Test
    fun moreContainsRemoveAndOpensTheDeviceConfirmation() {
        show(sampleDetailState())
        rule.onNodeWithText("Remove…").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Remove…").performClick()
        assertEquals(listOf<BookDetailIntent>(BookDetailIntent.OnDeleteLocalBookClicked), intents)
    }

    @Test
    fun moreOpensTheCloudConfirmationForACloudBook() {
        val cloudBook = sampleDetailState().copy(
            libraryBookActions = LibraryBookActions(removeFromParrot = true, deleteFromDevice = false),
        )
        val current = mutableStateOf(cloudBook)
        show({ current.value })
        rule.onNodeWithContentDescription("More").performClick()
        // Labelled for what it does: the device copy stays.
        rule.onNodeWithText("Remove from Parrot Cloud…").performClick()
        assertEquals(listOf<BookDetailIntent>(BookDetailIntent.OnRemoveFromParrotClicked), intents)
        current.value = cloudBook.copy(showRemoveFromParrotConfirmation = true)
        rule.onNodeWithText("Remove from Parrot Cloud?").assertExists()
        rule.onNodeWithText("“Pride and Prejudice” will be removed from Parrot Cloud and your other " +
            "devices. It stays on this device.").assertExists()
    }

    @Test
    fun noMoreWhenNeitherEditNorRemoveIsAvailable() {
        show(sampleDetailState().copy(libraryBookActions = LibraryBookActions(removeFromParrot = false, deleteFromDevice = false)))
        rule.onNodeWithContentDescription("Delete").assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove from Parrot Cloud").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").assertDoesNotExist()
    }

    @Test
    fun editLivesInMoreAndClosesTheMenu() {
        var edits = 0
        show(sampleDetailState(), onEdit = { edits++ })
        rule.onNodeWithContentDescription("Edit details").assertDoesNotExist()
        rule.onNodeWithText("Edit details").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Edit details").performClick()
        rule.onNodeWithText("Remove…").assertDoesNotExist()
        assertEquals(1, edits)
        assertEquals(emptyList(), intents)
    }

    @Test
    fun moreSeparatesTheDestructiveActionFromEditDetails() {
        show(sampleDetailState(), onEdit = {})
        rule.onNodeWithContentDescription("More").performClick()
        val edit = rule.onNodeWithText("Edit details").getUnclippedBoundsInRoot()
        val remove = rule.onNodeWithText("Remove…").getUnclippedBoundsInRoot()
        val gap = remove.top - edit.bottom
        assertTrue(gap >= 12.dp, "Expected a visible gap before Remove, got $gap")
    }

    @Test
    fun theConfirmSaysWhatIsDeletedAndDeleteConfirms() {
        show(sampleDetailState().copy(showDeleteLocalBookConfirmation = true))
        rule.onNodeWithText("Remove “Pride and Prejudice”?").assertExists()
        rule.onNodeWithText("This removes the book from Parrot on this device. If you imported it " +
            "from a file, that file is not touched. This can’t be undone.").assertExists()
        rule.onNodeWithText("Remove").performClick()
        // The manage sheet's "Delete from this device…" confirms through the same intent.
        assertEquals(listOf<BookDetailIntent>(BookDetailIntent.OnDeleteLocalBookConfirmed), intents)
    }
}
