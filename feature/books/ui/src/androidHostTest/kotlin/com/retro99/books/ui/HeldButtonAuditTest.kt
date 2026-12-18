package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppError
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.detail.BookDetailAbout
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.detail.BookCopySheets
import com.retro99.books.ui.detail.BookCopyViewState
import com.retro99.books.ui.detail.CopyFormatOption
import com.retro99.books.ui.detail.CopyMatch
import com.retro99.books.ui.detail.CopyStep
import com.retro99.books.ui.detail.CopyTarget
import com.retro99.books.ui.model.LinkedCopyUiModel
import androidx.compose.ui.test.hasText
import com.retro99.books.ui.detail.BookDetailError
import com.retro99.books.ui.detail.CopyFolderExistsContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import com.retro99.books.ui.detail.DetailButton
import com.retro99.books.ui.links.LinkConfirmationBody
import com.retro99.books.ui.links.LinkPickerIntent
import com.retro99.books.ui.links.LinkPickerScreenContent
import com.retro99.books.ui.links.LinkPickerViewState
import com.retro99.books.ui.links.LinkReviewIntent
import com.retro99.books.ui.links.LinkReviewScreenContent
import com.retro99.books.ui.links.LinkReviewViewState
import com.retro99.books.ui.list.NoResults
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.SeriesUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_reset_filters
import org.junit.After
import org.junit.Assert.assertEquals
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
 * The button audit items that waited for the Library redesign (M6 to M10, M22, L3): every button
 * on the book page and the link screens is an Ember button, so a main one is 52dp and any other
 * one at least a 48dp target.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeldButtonAuditTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun show(content: @Composable () -> Unit) = rule.setContent { ParrotTheme(EmberMode.Night) { content() } }

    private val longDescription = (1..12).joinToString("") { "<p>Paragraph $it of a long description that goes on.</p>" }
    private val sample get() = BooksScreenshotTest.book

    @Test
    fun `detail buttons are 48dp and a main one 52dp`() {
        show {
            Column {
                DetailButton("Plain", onClick = {})
                DetailButton("Neutral", onClick = {}, neutral = true)
                DetailButton("Soft", onClick = {}, secondary = true)
                DetailButton("Remove…", onClick = {}, destructive = true)
                DetailButton("Main", onClick = {}, primary = true)
            }
        }
        listOf("Plain", "Neutral", "Soft", "Remove…").forEach { rule.onNodeWithText(it).assertHeightIsAtLeast(48.dp) }
        rule.onNodeWithText("Main").assertHeightIsAtLeast(52.dp)
    }

    @Test
    fun `link review Try again is a 48dp button`() {
        show {
            LinkReviewScreenContent(
                LinkReviewViewState(isLoading = false, catalogueFailures = mapOf("s1" to AppError.ApiError(500))),
                IntentDispatcher<LinkReviewIntent> { },
            )
        }
        rule.onNodeWithText("Try again").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `link picker Try again is a 48dp button`() {
        show {
            LinkPickerScreenContent(
                LinkPickerViewState(isLoading = false, catalogueFailures = mapOf("s1" to AppError.ApiError(500))),
                TextFieldState(),
                IntentDispatcher<LinkPickerIntent> { },
            )
        }
        rule.onNodeWithText("Try again").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `link confirmation sheet has a 52dp confirm and a 48dp cancel`() {
        show {
            LinkConfirmationBody(sample, sample.copy(uuid = "other"), isLinking = false, error = null,
                onDismiss = {}, onConfirm = {})
        }
        rule.onNodeWithText("Same book").performScrollTo().assertHeightIsAtLeast(52.dp)
        rule.onNodeWithText("Cancel").performScrollTo().assertHeightIsAtLeast(48.dp)
    }

    /** A landscape phone or the IME up leaves little height: both buttons must stay reachable by scrolling. */
    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h320dp")
    fun `link confirmation buttons stay reachable on a 320dp tall window`() {
        show {
            LinkConfirmationBody(sample, sample.copy(uuid = "other"), isLinking = false, error = null,
                onDismiss = {}, onConfirm = {})
        }
        rule.onNodeWithText("Same book").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(52.dp)
        rule.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `Clear search on an empty result is a 48dp button`() {
        show { NoResults(query = "zzz", onClearSearch = {}) }
        rule.onNodeWithText("Clear search").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `Read more is a 48dp button`() {
        show { BookDetailAbout(longDescription) }
        rule.waitForIdle()
        rule.onNodeWithText("Read more").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `the series pill is a 48dp button`() {
        show {
            bookDetailContent(sampleDetailState().copy(book = sample.copy(series = listOf(SeriesUiModel("s1", "Austen", null)))))
        }
        rule.onNodeWithText("Austen ›").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `Manage is a 48dp button`() {
        show { bookDetailContent() }
        rule.onNodeWithText("Manage downloads & copies ›").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `keeping this device's position is a 48dp button`() {
        val progress = BookProgressInfoUiModel(sample.uuid, localProgression = 0.3, remoteProgression = 0.5, hasAnyCached = true)
        show { bookDetailContent(sampleDetailState().copy(progressInfo = progress)) }
        rule.onNodeWithText("Keep this device’s position").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `Reset filters is in sentence case`() {
        var label = ""
        show { label = stringResource(StringRes.books_reset_filters) }
        rule.waitForIdle()
        assertEquals("Reset filters", label)
    }

    private fun height(text: String) = rule.onNodeWithText(text).getBoundsInRoot().let { it.bottom - it.top }

    @Test
    fun `buttons in one row are one height`() {
        show { BookDetailError(onRetry = {}, onServers = {}, modifier = Modifier) }
        assertEquals(height("Servers"), height("Try again"))
    }

    @Test
    fun `copy folder exists buttons are one height`() {
        show { CopyFolderExistsContent(dispatch = {}, onLinkCopy = {}) }
        assertEquals(height("Close"), height("Same book as…"))
    }

    @Test
    fun `a primary that stands alone stays 52dp`() {
        show { DetailButton("Alone", onClick = {}, primary = true) }
        rule.onNodeWithText("Alone").assertHeightIsAtLeast(52.dp)
    }

    private val copyBase = BookCopyViewState(
        title = "Pride and Prejudice",
        sourceKind = "Storyteller",
        target = CopyTarget.Possible(BookType.READALOUD, 4_200_000, audiobookLeftOut = true),
    )

    private fun heightOfPrefix(prefix: String) =
        rule.onNode(hasText(prefix, substring = true)).getBoundsInRoot().let { it.bottom - it.top }

    // Fails before the round 2 fix: Cancel is 48dp and the confirm was 52dp.
    @Test
    fun `copy formats confirm row is one height`() {
        show {
            BookCopySheets(copyBase.copy(
                step = CopyStep.Formats,
                formats = listOf(CopyFormatOption(BookType.READALOUD, 4_200_000, keepable = true)),
                selectedFormat = BookType.READALOUD,
            )) {}
        }
        assertEquals(height("Cancel"), heightOfPrefix("Copy ·"))
    }

    // Pins: already even since round 2.
    @Test
    fun `copy duplicate row is one height`() {
        show {
            BookCopySheets(copyBase.copy(
                step = CopyStep.Duplicate,
                match = CopyMatch("parrot:abc", "Pride and Prejudice", listOf("Jane Austen"), confident = true),
            )) {}
        }
        assertEquals(height("Copy anyway"), height("Same book"))
    }

    @Test
    fun `copy already there row is one height`() {
        val linked = LinkedCopyUiModel("k", "s", "u", "Pride and Prejudice", BookHome.Audiobookshelf,
            false, true, false, false)
        show { BookCopySheets(copyBase.copy(step = CopyStep.AlreadyThere, alreadyThereCopy = linked)) {} }
        assertEquals(height("Close"), height("Open"))
    }

    @Test
    fun `copy target Copy button is 48dp like the other rows`() {
        show { BookCopySheets(copyBase.copy(step = CopyStep.Targets)) {} }
        assertEquals(48f, height("Copy").value, 0.5f)
    }
}
