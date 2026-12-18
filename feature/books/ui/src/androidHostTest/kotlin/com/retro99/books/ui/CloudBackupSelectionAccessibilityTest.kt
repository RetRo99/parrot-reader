package com.retro99.books.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.list.CloudBackupSelectionSheet
import com.retro99.books.ui.model.CloudBackupBook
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
import resources.translations.Res
import resources.translations.cloud_backup_reason_generic

/** The "Add to Parrot Cloud" sheet: heading, a cover read once, an error that is announced. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudBackupSelectionAccessibilityTest {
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

    @Test
    fun headingCoverAndAnnouncedError() {
        val book = BooksScreenshotTest.book
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                CloudBackupSelectionSheet(
                    books = listOf(CloudBackupBook(book, listOf("ebook"), 750_000)),
                    selectedBookIds = setOf(book.uuid),
                    selectedBytes = 750_000,
                    availableBytes = 100,
                    storageLoading = false,
                    storageUnavailable = false,
                    rightsAttested = true,
                    isAdding = false,
                    failed = true,
                    failureReason = Res.string.cloud_backup_reason_generic,
                    onBookToggled = { _, _ -> },
                    onSelectAll = {},
                    onSelectNone = {},
                    onRightsChanged = {},
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        rule.onAllNodes(isHeading() and hasText("Add to Parrot Cloud")).assertCountEquals(1)
        rule.onAllNodes(hasContentDescription(book.title), useUnmergedTree = true).assertCountEquals(0)
        // Not enough space and the failure both appear without a screen change.
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertCountEquals(2)
    }
}
