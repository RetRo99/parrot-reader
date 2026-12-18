package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Frame
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.recap.ReaderRecapViewModel
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Back and the scrim inside the Listen panel leave the top page, not the panel (R2 review). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListenPanelBackTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun koin() {
        KoinPlatform.startKoin(emptyList(), Level.NONE)
        getKoin().createScope<ReaderScope>("book").declare<BookController>(NoBook)
        getKoin().declare(ReaderRecapViewModel("book", NoRecaps, NoRecapSettings, NoDismissals, RecordingAnalytics()))
        getKoin().declare<SpeechEndpointSettings>(NoSpeechServer)
        getKoin().declare<SpeechEndpointEngine>(NoSpeechEngine)
    }

    @After fun stop() = stopKoin()

    private var state by mutableStateOf(panelState(ListenPanelState.Closed))

    /** The intents the ViewModel handles, applied to the state the way its handlers do. */
    private fun show(initial: ReaderViewState) {
        state = initial
        rule.setContent {
            Frame(EmberMode.Day) {
                ReaderOverlayContent(
                    "book",
                    state,
                    IntentDispatcher { intent -> state = state.applyPanel(intent) },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun backFromTheSupertonicTermsReturnsToVoices() {
        show(panelState(ListenPanelState.Voice))
        scrollTo("Download", substring = true)
        rule.onNodeWithText(TERMS_TITLE).assertExists()
        back()
        rule.onNodeWithText(TERMS_TITLE).assertDoesNotExist()
        rule.onNode(VOICES_HEADING).assertExists()
        scrollTo("Download", substring = true)
        rule.onNodeWithText(TERMS_TITLE).assertExists()
        scrimTap()
        rule.onNodeWithText(TERMS_TITLE).assertDoesNotExist()
        rule.onNode(VOICES_HEADING).assertExists()
    }

    @Test fun backFromTheSpeechServerSetupReturnsToVoiceManagement() {
        show(panelState(ListenPanelState.Voice))
        scrollTo(MANAGE_VOICES)
        rule.onNode(MANAGEMENT_HEADING).assertExists()
        scrollTo("Set up")
        rule.onNodeWithText("Advanced").assertExists()
        back()
        rule.onNodeWithText("Advanced").assertDoesNotExist()
        rule.onNode(MANAGEMENT_HEADING).assertExists()
        scrollTo("Set up")
        rule.onNodeWithText("Advanced").assertExists()
        scrimTap()
        rule.onNodeWithText("Advanced").assertDoesNotExist()
        rule.onNode(MANAGEMENT_HEADING).assertExists()
        back()
        rule.onNode(VOICES_HEADING).assertExists()
        rule.onNode(MANAGEMENT_HEADING).assertDoesNotExist()
    }

    // QA-BUG-2303 2304: one way back on Voices and on the terms, no X beside it.
    @Test fun voicesAndTermsEachHaveOneBackControlAndNoClose() {
        show(panelState(ListenPanelState.Voice))
        rule.onAllNodesWithContentDescription("Back").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Close").assertCountEquals(0)
        scrollTo("Download", substring = true)
        rule.onNodeWithText(TERMS_TITLE).assertExists()
        rule.onAllNodesWithContentDescription("Back").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Close").assertCountEquals(0)
    }

    // Round 2: Advanced holds the request type and the model, and says whether it is open.
    @Test fun advancedOnTheSpeechServerOpensTheRequestTypeAndSaysSo() {
        show(panelState(ListenPanelState.Voice))
        scrollTo(MANAGE_VOICES)
        rule.onNode(MANAGEMENT_HEADING).assertExists()
        scrollTo("Set up")
        rule.onNodeWithText("Request type").assertDoesNotExist()
        rule.onNodeWithText("Advanced").assert(stateIs("Collapsed")).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("Request type").assertExists()
        rule.onNodeWithText("Advanced").assert(stateIs("Expanded"))
    }

    /** R2 review: the real overlay wiring goes Listen -> Voice -> Back -> Listen -> Close. */
    @Test fun listenVoiceBackListenCloseThroughTheRealOverlay() {
        val intents = mutableListOf<ReaderIntent>()
        state = panelState(ListenPanelState.Listen)
        rule.setContent {
            Frame(EmberMode.Day) {
                ReaderOverlayContent(
                    "book",
                    state,
                    IntentDispatcher { intent -> intents += intent; state = state.applyPanel(intent) },
                )
            }
        }
        rule.onNode(LISTENING_HEADING).assertExists()
        rule.onAllNodes(isDialog()).assertCountEquals(1)
        rule.onNodeWithText("Change").performScrollTo().performClick()
        rule.onNode(VOICES_HEADING).assertExists()
        rule.onNode(LISTENING_HEADING).assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNode(LISTENING_HEADING).assertExists()
        rule.onNode(VOICES_HEADING).assertDoesNotExist()
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onAllNodes(isDialog()).assertCountEquals(0)
        assertEquals(
            listOf(ReaderIntent.OpenVoiceSettings, ReaderIntent.CloseVoiceSettings, ReaderIntent.ToggleListenSheet),
            intents.filter { intent ->
                intent == ReaderIntent.OpenVoiceSettings ||
                    intent == ReaderIntent.CloseVoiceSettings ||
                    intent == ReaderIntent.ToggleListenSheet
            },
        )
        assertEquals(ListenPanelState.Closed, state.listenPanel)
    }

    /** R2 review: rotation drops the composition; the page comes back from the retained state alone. */
    @Test fun theVoicePageRestoresFromTheRetainedStateAfterRecreation() {
        val retained = panelState(ListenPanelState.Voice)
        var attached by mutableStateOf(true)
        rule.setContent {
            Frame(EmberMode.Day) {
                if (attached) {
                    ReaderOverlayContent("book", retained, IntentDispatcher { })
                }
            }
        }
        rule.onNode(VOICES_HEADING).assertExists()
        // Rotation destroys the composition; the state the ViewModel retains is all that comes back.
        rule.runOnIdle { attached = false }
        rule.runOnIdle { attached = true }
        rule.onNode(VOICES_HEADING).assertExists()
        rule.onAllNodes(isDialog()).assertCountEquals(1)
    }

    private fun stateIs(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun scrimTap() {
        rule.onRoot().performTouchInput { click(Offset(centerX, height * 0.03f)) }
        rule.waitForIdle()
    }

    /** The voices list is lazy: items below the viewport are not in the tree until scrolled to. */
    private fun scrollTo(text: String, substring: Boolean = false) {
        val button = hasText(text, substring = substring).and(hasClickAction())
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(button)
        rule.onNode(button).performClick()
    }

    private fun ReaderViewState.applyPanel(intent: ReaderIntent): ReaderViewState = when (intent) {
        ReaderIntent.OpenVoiceSettings -> openingListenPanel(listenPanel.voice())
        ReaderIntent.CloseVoiceSettings -> copy(listenPanel = listenPanel.back())
        ReaderIntent.ToggleListenSheet ->
            openingListenPanel(if (isListenSheetVisible) listenPanel.close() else listenPanel.open())
        else -> this
    }

    private object NoSpeechServer : SpeechEndpointSettings {
        override val config = flowOf(SpeechEndpointConfig())
        override suspend fun current() = SpeechEndpointConfig()
        override suspend fun save(config: SpeechEndpointConfig, keyTyped: Boolean) = Unit
        override suspend fun clear() = Unit
        override fun noticeAccepted(origin: String) = flowOf(false)
        override suspend fun isNoticeAccepted(origin: String) = false
        override suspend fun acceptNotice(origin: String) = Unit
    }

    private object NoSpeechEngine : SpeechEndpointEngine {
        override suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float) =
            SpeechResult.Failed(SpeechFailure.NETWORK)
    }

    companion object {
        private const val TERMS_TITLE = "Supertonic 3 terms"
        private const val MANAGE_VOICES = "Other languages and your own voice"
        private val VOICES_HEADING = isHeading().and(hasText("Who reads"))
        private val MANAGEMENT_HEADING = isHeading().and(hasText("Voices"))
        private val LISTENING_HEADING = isHeading().and(hasText("Chapter 3"))

        private fun panelState(page: ListenPanelState) = ReaderViewState(
            bookType = BookType.EBOOK,
            bookUuid = "book",
            isTtsReadAloud = true,
            isListening = true,
            listenPanel = page,
            ttsVoices = SUPERTONIC_VOICES,
            hasAcceptedSupertonicTerms = false,
            ttsSentenceNumber = 3,
            ttsSentenceCount = 30,
            publicationState = PublicationState(
                publication = null,
                settings = ReaderSettingsUiModel(),
                position = PositionUiModel(
                    createdAt = null,
                    href = "c3.xhtml",
                    type = "application/xhtml+xml",
                    title = "Chapter 3",
                    progression = 0.4,
                    position = 12,
                    totalProgression = 0.07,
                    chapterIndex = 2,
                    totalChapters = 61,
                ),
            ),
            chapterInfo = ChapterInfo(currentPage = 3, totalPages = 10),
        )
    }
}
