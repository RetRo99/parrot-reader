package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.reader.domain.recap.RecapBannerDismissals
import com.retro99.reader.domain.recap.RecapRepository
import com.retro99.reader.domain.recap.RecapRequestResult
import com.retro99.reader.domain.recap.RecapSettings
import com.retro99.reader.ui.recap.ReaderRecapViewModel
import kotlinx.coroutines.flow.flowOf
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.NativeReaderTap
import com.retro99.reader.ui.navigator.NativeReaderTapEvent
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import com.retro99.reader.ui.publication.PublicationState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import org.koin.mp.KoinPlatform.getKoin
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * EPUB keeps one location line when its controls open or close. The book scrubber is present only with the controls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderStripWidthTest {
    @get:Rule(order = 0)
    val window = object : ExternalResource() {
        override fun before() {
            Shot.TabletNight.prepare()
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun koin() {
        KoinPlatform.startKoin(emptyList(), Level.NONE); getKoin().createScope<ReaderScope>("book").declare<BookController>(NoBook)
        // The recap pill in the top bar builds its view model from the root scope.
        getKoin().declare(ReaderRecapViewModel("book", NoRecaps, NoRecapSettings, NoDismissals, RecordingAnalytics()))
    }

    @After fun stop() = stopKoin()

    private val state = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        publicationState = PublicationState(
            publication = null,
            settings = ReaderSettingsUiModel(),
            position = PositionUiModel(
                createdAt = null, href = "c3.xhtml", type = "application/xhtml+xml", title = "Chapter 3",
                progression = 0.4, position = 12, totalProgression = 0.07, chapterIndex = 2, totalChapters = 61,
            ),
        ),
        chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
        tableOfContents = listOf(TocItemUiModel("c3.xhtml", "Chapter 3"), TocItemUiModel("c4.xhtml", "Chapter 4")),
        bookSearchReadingOrder = listOf("c3.xhtml", "c4.xhtml"),
    )

    @Test fun quietEpubShowsOnePositionAndOffersTheScrubberWithControls() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Frame(EmberMode.Night) {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
                    ReaderOverlayContent("book", state, com.retro99.base.ui.IntentDispatcher {})
                }
            }
        }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Page 3 of 10 in chapter").assertExists()
        rule.onNodeWithText("7% of book").assertExists()
        rule.onNodeWithContentDescription("Position").assertDoesNotExist()

        rule.runOnIdle { NoBook.tapCenter() }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Page 3 of 10 in chapter").assertExists()
        rule.onNodeWithContentDescription("Position").assertExists()

        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithText("Page 3 of 10 in chapter").assertExists()
        rule.onNodeWithContentDescription("Position").assertDoesNotExist()
    }

}

internal object NoBook : BookController {
    override val hasMediaOverlays = false
    override val currentLocator = MutableStateFlow(
        LocatorState(href = "c1.xhtml", type = "application/xhtml+xml", title = null, progression = null, position = null, totalProgression = null, fragments = null),
    )
    override val sentenceDoubleTapEvents = MutableSharedFlow<SentenceDoubleTapEvent>()
    override val handlesNativeTaps = true
    override val nativeReaderTaps = MutableSharedFlow<NativeReaderTapEvent>(extraBufferCapacity = 1)

    fun tapCenter() {
        nativeReaderTaps.tryEmit(NativeReaderTapEvent.Press(NativeReaderTap(0.5, 0.5), atMs = 0, windowMs = 0))
    }
    override fun goToNextPage() = Unit
    override fun goToPreviousPage() = Unit
    override fun goToChapter(href: String) = Unit
    override fun goToLocator(locator: LocatorState) = Unit
    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    override suspend fun getVisibleSentenceId(): String? = null
    override fun close() = Unit
}

internal object NoRecaps : RecapRepository {
    override fun observeRecap(sessionId: String) = flowOf(null)
    override fun observeLatestForBook(bookId: String) = flowOf(null)
    override fun observeHistory(bookId: String) = flowOf(emptyList<com.retro99.reader.domain.recap.SessionRecap>())
    override suspend fun retry(sessionId: String) = error("unused")
    override suspend fun request(sessionId: String): RecapRequestResult = error("unused")
    override suspend fun delete(sessionId: String) = Unit
    override fun observeProgression(bookId: String) = flowOf(null)
}

internal object NoRecapSettings : RecapSettings {
    override fun observeCloudRecapsEnabled() = flowOf(false)
    override fun observeConsentGiven() = flowOf(false)
    override suspend fun isCloudRecapsEnabled() = false
    override suspend fun setCloudRecapsEnabled(enabled: Boolean) = Unit
}

internal object NoDismissals : RecapBannerDismissals {
    override suspend fun isDismissed(sessionId: String) = false
    override suspend fun dismiss(sessionId: String) = Unit
}
