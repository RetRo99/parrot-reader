package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.list.BulkDeleteDialog
import com.retro99.books.ui.list.BulkNotice
import com.retro99.books.ui.list.BulkUndoBar
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The bulk Delete's confirm and notice wording (round 2 of library-bulk-select). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class BulkDeleteWordingTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun oneBookUsesTheOneBookSentenceAndUndeletablePicksGetTheirOwn() {
        compose.setContent {
            ParrotTheme { BulkDeleteDialog(listOf(book("a", "Alpha")), kept = 2, onDismiss = {}, onConfirm = {}) }
        }
        compose.onNodeWithText(
            "“Alpha” will be removed from Parrot on this device. The file you imported it from is not touched.",
            substring = true,
        ).assertExists()
        compose.onNodeWithText("2 picked books can’t be removed here and stay picked.", substring = true).assertExists()
    }

    @Test
    fun aPartialFailureNamesBoth() {
        compose.setContent {
            ParrotTheme { BulkUndoBar(BulkNotice.Deleted(books = 2, failedTitles = listOf("Alpha")), intentDispatcher = IntentDispatcher {}) }
        }
        compose.onNodeWithText("Removed 2 books · Couldn’t remove 1: “Alpha”").assertExists()
    }

    private fun book(uuid: String, title: String) = BookUiModel.LibraryBook(
        uuid = uuid,
        serverId = "parrot",
        serverType = null,
        title = title,
        description = null,
        coverUrl = null,
        author = null,
        publicationDate = null,
        addedAt = "2026-10-19",
        lastOpenedAt = null,
        home = BookHome.ThisDevice,
        mediaResources = listOf(
            MediaResourceUiModel(
                mediaType = "ebook",
                localPath = "/books/$uuid.epub",
                remoteAvailability = "None",
                size = null,
                contentHash = null,
                contentHashAlgorithm = null,
                cloudBookFileId = null,
            ),
        ),
    )
}
