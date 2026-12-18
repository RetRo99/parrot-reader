package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.NativeReaderTap
import com.retro99.reader.ui.navigator.NativeReaderTapEvent
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.recap.ReaderRecapViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import org.koin.mp.KoinPlatform.getKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * QA-BUG-2700 suspect 5 (and web QA-BUG-NEW-regfix-web-3): after a sheet closes, a middle tap must show the bars and the edge taps
 * must turn pages. The reader's bars state is shared commonMain code, so this walk covers Android and the web.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderBarsAfterSheetTest {
    @get:Rule(order = 0)
    val window = object : ExternalResource() {
        override fun before() {
            Shot.PhoneNight.prepare()
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun koin() {
        KoinPlatform.startKoin(emptyList(), Level.NONE); getKoin().createScope<ReaderScope>("book").declare<BookController>(NoBook)
        getKoin().declare(ReaderRecapViewModel("book", NoRecaps, NoRecapSettings, NoDismissals, RecordingAnalytics()))
    }

    @After fun stop() = stopKoin()

    private fun position(chapter: Int) = PositionUiModel(
        createdAt = null, href = "c$chapter.xhtml", type = "application/xhtml+xml", title = "Chapter $chapter",
        progression = 0.4, position = 12, totalProgression = 0.07, chapterIndex = chapter, totalChapters = 61,
    )

    private var state by mutableStateOf(
        ReaderViewState(
            bookType = BookType.EBOOK,
            bookUuid = "book",
            isTtsReadAloud = true,
            publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = position(2)),
            chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
        ),
    )
    private val intents = mutableListOf<ReaderIntent>()

    private fun show() {
        rule.setContent {
            Frame(EmberMode.Night) {
                ReaderOverlayContent(
                    "book", state,
                    IntentDispatcher { intent ->
                        intents += intent
                        state = when (intent) {
                            ReaderIntent.ToggleListenSheet ->
                                state.openingListenPanel(if (state.isListenSheetVisible) ListenPanelState.Closed else ListenPanelState.Listen)
                            ReaderIntent.ToggleToc -> state.copy(isContentsVisible = !state.isContentsVisible)
                            else -> state
                        }
                    },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun tap(across: Double) {
        rule.runOnIdle { NoBook.nativeReaderTaps.tryEmit(NativeReaderTapEvent.Press(NativeReaderTap(across, 0.5), atMs = 0, windowMs = 0)) }
        rule.waitForIdle()
    }

    private fun barsShown() = rule.onAllNodesWithText("Listen").fetchSemanticsNodes().isNotEmpty()

    private fun assertTapsWorkOnThePage() {
        if (barsShown()) tap(0.5)
        assertTrue("bars hide", !barsShown())
        tap(0.5)
        assertTrue("a middle tap shows the bars", barsShown())
        tap(0.5)
        assertTrue("a middle tap hides them again", !barsShown())
        intents.clear()
        tap(0.1)
        tap(0.9)
        assertEquals(listOf(ReaderIntent.GoToPreviousPage, ReaderIntent.GoToNextPage), intents)
    }

    @Test fun afterTheListeningSheetClosesTapsStillWork() {
        show()
        tap(0.5)
        rule.onNodeWithText("Listen").performClick()
        rule.waitForIdle()
        assertTrue(state.isListenSheetVisible)
        rule.runOnIdle { state = state.openingListenPanel(ListenPanelState.Closed) }
        rule.waitForIdle()
        assertTapsWorkOnThePage()
    }

    @Test fun afterTheContentsSheetClosesTapsStillWork() {
        show()
        tap(0.5)
        rule.onNodeWithText("Contents").performClick()
        rule.waitForIdle()
        assertTrue(state.isContentsVisible)
        rule.runOnIdle { state = state.copy(isContentsVisible = false) }
        rule.waitForIdle()
        assertTapsWorkOnThePage()
    }

    @Test fun afterAChapterJumpFromTheContentsTapsStillWork() {
        show()
        tap(0.5)
        rule.onNodeWithText("Contents").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            state = state.copy(
                isContentsVisible = false,
                publicationState = state.publicationState!!.copy(position = position(9)),
            )
        }
        rule.waitForIdle()
        assertTapsWorkOnThePage()
    }
}
