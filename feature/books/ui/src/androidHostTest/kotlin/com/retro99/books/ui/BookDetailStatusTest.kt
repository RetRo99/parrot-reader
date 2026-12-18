package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.formatMediumDate
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.detail.BookDetailContent
import com.retro99.books.ui.detail.BookDetailIntent
import com.retro99.books.ui.detail.BookDetailViewState
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.reader.domain.model.BookFileLength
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The book page's reading status, length and one-column order (Book details check, 2026-10-19). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookDetailStatusTest {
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

    private fun show(state: BookDetailViewState) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            BookDetailContent(state, IntentDispatcher { intents += it }, onServers = {},
                bottomNavigationHeight = 0.dp, savedSummary = null, onSavedItems = {}, shelves = SampleShelves)
        }
    }

    private val started = sampleDetailState().copy(progressInfo = BookProgressInfoUiModel(
        bookUuid = BooksScreenshotTest.book.uuid, localProgression = 0.35, remoteProgression = null, hasAnyCached = true,
    ))

    @Test
    fun anUnfinishedBookShowsItsPercentAndOffersMarkAsFinished() {
        show(started)
        rule.onNodeWithText("35%").assertExists()
        rule.onNodeWithText("Continue reading", substring = true).assertExists()
        rule.onNodeWithText("Finished").assertDoesNotExist()
        rule.onNodeWithText("Mark as finished").performClick()
        assertEquals(listOf<BookDetailIntent>(BookDetailIntent.OnMarkFinishedClicked(finished = true)), intents)
    }

    @Test
    fun aFinishedBookShowsFinishedInPlaceOfThePercentAndOffersMarkAsUnread() {
        show(started.copy(isFinished = true))
        rule.onNodeWithText("Finished").assertExists()
        rule.onNodeWithText("35%").assertDoesNotExist()
        rule.onNodeWithText("Continue reading", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Read").assertExists()
        rule.onNodeWithText("Mark as finished").assertDoesNotExist()
        rule.onNodeWithText("Mark as unread").performClick()
        assertEquals(listOf<BookDetailIntent>(BookDetailIntent.OnMarkFinishedClicked(finished = false)), intents)
    }

    @Test
    fun aFinishedBookShowsTheDateItWasMarkedFinished() {
        val march15 = 1_773_576_000_000L // 2026-03-15 12:00 UTC: the same calendar day in every zone up to 11 hours off
        show(started.copy(isFinished = true, finishedAtMillis = march15))
        rule.onNodeWithText("Finished · ${formatMediumDate(2026, 3, 15)}").assertExists()
        rule.onNodeWithText("35%").assertDoesNotExist()
    }

    @Test
    fun aBookFinishedBeforeItWasEverOpenedShowsFinished() {
        show(sampleDetailState().copy(isFinished = true))
        rule.onNodeWithText("Finished").assertExists()
        rule.onNodeWithText("Mark as unread").assertExists()
    }

    @Test
    fun aNeverOpenedEbookShowsItsLengthFromTheFile() {
        show(sampleDetailState().copy(fileLength = BookFileLength(pages = 320, pagesEstimated = true, audioDurationMs = null)))
        rule.onNodeWithText("Length").assertExists()
        rule.onNodeWithText("about 320 pages").assertExists()
    }

    @Test
    fun printedPagesAreShownWithoutAbout() {
        show(sampleDetailState().copy(fileLength = BookFileLength(pages = 312, pagesEstimated = false, audioDurationMs = null)))
        rule.onNodeWithText("312 pages").assertExists()
    }

    @Test
    fun aReadAlongShowsItsPagesAndNarrationTime() {
        show(sampleDetailState().copy(fileLength = BookFileLength(pages = 2, pagesEstimated = true, audioDurationMs = 3_720_000)))
        rule.onNodeWithText("about 2 pages · 1 h 2 min").assertExists()
    }

    @Test
    fun oneColumnPutsAboutAndFactsBeforeShelvesAndStorage() {
        show(sampleDetailState())
        // positionInRoot, not boundsInRoot: the bounds are clipped to the screen, and the page scrolls past it.
        fun top(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        val status = top("Mark as finished")
        val about = top("ABOUT")
        val facts = top("Edition published")
        val shelves = top("To read")
        val storage = top("Manage downloads")
        assertTrue(status < about, "status $status, about $about")
        assertTrue(about < facts, "about $about, facts $facts")
        assertTrue(facts < shelves, "facts $facts, shelves $shelves")
        assertTrue(shelves < storage, "shelves $shelves, storage $storage")
    }
}
