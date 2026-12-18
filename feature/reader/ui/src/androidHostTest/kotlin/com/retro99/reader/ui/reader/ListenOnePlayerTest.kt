package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.recap.ReaderRecapViewModel
import org.junit.After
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

/** Read aloud report P1 #1: one set of transport controls in the tree, with the Listen sheet open or closed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListenOnePlayerTest {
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

    private fun listening(sheetOpen: Boolean) = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        isTtsReadAloud = true,
        isListening = true,
        listenPanel = if (sheetOpen) ListenPanelState.Listen else ListenPanelState.Closed,
        ttsSentenceNumber = 3,
        ttsSentenceCount = 30,
        publicationState = PublicationState(
            publication = null,
            settings = ReaderSettingsUiModel(),
            position = PositionUiModel(
                createdAt = null, href = "c3.xhtml", type = "application/xhtml+xml", title = "Chapter 3",
                progression = 0.4, position = 12, totalProgression = 0.07, chapterIndex = 2, totalChapters = 61,
            ),
        ),
        chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
    )

    private fun show(state: ReaderViewState) {
        rule.setContent {
            Frame(EmberMode.Night) { ReaderOverlayContent("book", state, IntentDispatcher { }) }
        }
        rule.waitForIdle()
    }

    @Test fun sheetClosedTheMiniPlayerHasTheSinglePlayAction() {
        show(listening(sheetOpen = false))
        rule.onAllNodesWithContentDescription("Play").assertCountEquals(1)
        listOf("Previous sentence", "Next sentence").forEach { name ->
            rule.onAllNodesWithContentDescription(name).assertCountEquals(0)
        }
    }

    @Test fun sheetOpenOnlyTheSheetsPlayAndSkips() {
        show(listening(sheetOpen = true))
        listOf("Play", "Previous sentence", "Next sentence").forEach { name ->
            rule.onAllNodesWithContentDescription(name).assertCountEquals(1)
        }
    }
}
