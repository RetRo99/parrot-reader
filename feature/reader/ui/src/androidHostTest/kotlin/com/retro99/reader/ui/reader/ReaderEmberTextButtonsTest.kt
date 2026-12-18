package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.EmberNightColors
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.tts.TtsVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.koin.core.context.stopKoin
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import org.koin.mp.KoinPlatform.getKoin
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * dfix-audit-held-2 (audit M16, M17): the reader's text buttons are Ember text buttons, not raw Material
 * ones: a 16sp bold label (accentText, or the snackbar's own action colour on its dark fill), a button
 * role and at least 48dp tall. What a tap does is the same as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderEmberTextButtonsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    // The voices sheet reads the speech-server settings from Koin.
    @Before fun koin() {
        KoinPlatform.startKoin(emptyList(), Level.NONE)
        getKoin().declare<SpeechEndpointSettings>(NoSpeechServer)
        getKoin().declare<SpeechEndpointEngine>(NoSpeechEngine)
    }

    @After fun stop() = stopKoin()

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

    private val actions = AudioSheetActions(
        onDismiss = {}, onStop = {}, onPlayPause = {}, onSeek = {}, onSkipBack = {}, onSkipForward = {},
        onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
        onChangeVoice = {}, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {},
        onCancelSleepTimer = {}, onPrepareChapter = {}, onCancelChapterPreparation = {},
        onDeletePreparedChapter = {},
    )

    private fun sheet() = AudioSheetUi(
        isNarration = false, chapterLabel = "Arrival", isPlaying = false, isLoading = false,
        positionMs = 60_000, totalMs = 600_000, sentencePosition = null, speed = 1f, rate = 1f, pitch = 1f,
        voice = null, isVoicePreparing = false, preparationProgress = null, voiceDownloadFailed = false,
        sleepRemainingMs = null, isAudioOnly = false, isEink = false, isAwayFromVoice = true,
    )

    private val awayFromVoice = NowPlayingUi(
        isNarration = false, title = "Book", subtitle = "Chapter 2", miniLabel = "Chapter 2", stripLabel = "Chapter 2",
        progress = 0.3f, isPlaying = true, isLoading = false, description = "Reading aloud", isAwayFromVoice = true,
    )

    /** The label's resolved style, read from its text layout. */
    private fun SemanticsNodeInteraction.label(): TextStyle {
        val layout = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        return layout.first().layoutInput.style
    }

    private fun assertEmberTextButton(text: String, color: Color) {
        val button = rule.onNodeWithText(text)
        button.assertHeightIsAtLeast(48.dp)
        button.assertHasClickAction()
        assertEquals(Role.Button, button.fetchSemanticsNode().config[SemanticsProperties.Role])
        val style = rule.onNodeWithText(text, useUnmergedTree = true).label()
        assertEquals("$text colour", color, style.color)
        assertEquals("$text size", 16.sp, style.fontSize)
        assertTrue("$text bold", (style.fontWeight?.weight ?: 0) >= 700)
    }

    // A snackbar's fill is the page's ink, so its actions use the other palette's accent text (inversePrimary).
    @Test fun theMissingVoiceBannerButtonsAreEmberTextButtons() {
        var downloaded = 0
        var picked = 0
        var dismissed = 0
        val voice = TtsVoice(id = "kokoro:heart", name = "Heart", locale = "en", isNeural = true, isDownloaded = false)
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                TtsVoiceMissingBar("Heart", voice, { downloaded++ }, { picked++ }, { dismissed++ })
            }
        }
        assertEmberTextButton("Download Kokoro", EmberNightColors.accentText)
        assertEmberTextButton("Pick another voice", EmberNightColors.accentText)
        assertEmberTextButton("Close", EmberNightColors.accentText)
        rule.onNodeWithText("Pick another voice").performClick()
        assertEquals(1, picked)
        rule.onNodeWithText("Close").performClick()
        assertEquals(2, dismissed)
        assertEquals(0, downloaded)
        rule.onNodeWithText("Download Kokoro").performClick()
        assertEquals(1, downloaded)
    }

    @Test fun theSavePositionRetryIsAnEmberTextButton() {
        var retried = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) { PositionSaveFailedSnackbar(true, { retried++ }) }
        }
        assertEmberTextButton("Retry", EmberNightColors.accentText)
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
    }

    @Test fun backToTheVoiceInTheListeningPanelIsAnEmberTextButton() {
        var back = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(sheet().copy(isPlaying = true), false, false, actions.copy(onBackToVoice = { back++ }))
            }
        }
        assertEmberTextButton("Show it on the page", EmberDayColors.accentText)
        rule.onNodeWithText("Show it on the page").performClick()
        assertEquals(1, back)
    }

    @Test fun backToTheVoiceInThePhoneMiniPlayerIsAnEmberTextButton() {
        var back = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderMiniPlayer(awayFromVoice, onOpen = {}, onPlayPause = {}, onStop = {}, onBackToVoice = { back++ })
            }
        }
        assertEmberTextButton("Back to the voice", EmberDayColors.accentText)
        rule.onNodeWithText("Back to the voice").performClick()
        assertEquals(1, back)
    }

    @Config(qualifiers = "w1280dp-h800dp")
    @Test fun backToTheVoiceInTheWebListenBarIsAnEmberTextButton() {
        var back = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                WebListenBar(awayFromVoice, Ember.colors, {}, {}, {}, {}, {}, {}, { back++ })
            }
        }
        assertEmberTextButton("Back to the voice", EmberDayColors.accentText)
        rule.onNodeWithText("Back to the voice").performClick()
        assertEquals(1, back)
    }

    @Config(qualifiers = "w1280dp-h800dp")
    @Test fun theWideWebVoicesHeadersBackToReadAloudIsAnEmberTextButton() {
        var back = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalWebPointerLayout provides true) {
                    VoicesSheet(
                        voices = emptyList(), selectedVoiceId = null, pendingVoiceId = null, bookLanguage = null,
                        preparingVoicePackage = null, preparationProgress = null, failedVoicePackage = null,
                        packNeededFreeBytes = null, deletingVoicePackage = null, pendingMobileDataPack = null,
                        onConfirmMobileData = {}, onDeclineMobileData = {}, hasAcceptedSupertonicTerms = false,
                        previewingVoiceKey = null, isPreviewPlaying = false, isEink = false, onVoiceSelected = {},
                        onDownloadPackage = {}, onUpdatePackage = {}, onDeletePackage = {}, onRetryPackage = {},
                        onCancelPreparation = {}, onAcceptTermsAndDownload = {}, onAcceptTermsAndSelect = {},
                        onPreviewVoice = { _, _ -> }, onStopPreview = {}, onClose = {}, onBackToReadAloud = { back++ },
                    )
                }
            }
        }
        assertEmberTextButton("\u2039 Read aloud", EmberDayColors.accentText)
        rule.onNodeWithText("\u2039 Read aloud").performClick()
        assertEquals(1, back)
    }

    // QA-BUG-2750: "Other languages and your own voice" sits at the bottom of Who reads; the Voices page it opens kept that scroll offset and showed mid-list.
    @Config(qualifiers = "w360dp-h360dp")
    @Test fun theVoicesPageOpenedFromWhoReadsStartsAtItsTop() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                VoicesSheet(
                    voices = emptyList(), selectedVoiceId = null, pendingVoiceId = null, bookLanguage = null,
                    preparingVoicePackage = null, preparationProgress = null, failedVoicePackage = null,
                    packNeededFreeBytes = null, deletingVoicePackage = null, pendingMobileDataPack = null,
                    onConfirmMobileData = {}, onDeclineMobileData = {}, hasAcceptedSupertonicTerms = false,
                    previewingVoiceKey = null, isPreviewPlaying = false, isEink = false, onVoiceSelected = {},
                    onDownloadPackage = {}, onUpdatePackage = {}, onDeletePackage = {}, onRetryPackage = {},
                    onCancelPreparation = {}, onAcceptTermsAndDownload = {}, onAcceptTermsAndSelect = {},
                    onPreviewVoice = { _, _ -> }, onStopPreview = {}, onClose = {}, listeningChooser = true,
                )
            }
        }
        val manage = "Other languages and your own voice"
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(manage))
        rule.onNodeWithText(manage).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Voices").assertIsDisplayed()
        rule.onNodeWithText("NATURAL VOICES").assertIsDisplayed()
    }

    // QA-BUG-2752: keying the list state by page reset Who reads to its top on Back; "Other languages" is at its bottom and must still be on screen.
    @Config(qualifiers = "w360dp-h240dp")
    @Test fun theWhoReadsListKeepsItsPlaceWhenYouComeBackFromVoices() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                VoicesSheet(
                    voices = emptyList(), selectedVoiceId = null, pendingVoiceId = null, bookLanguage = null,
                    preparingVoicePackage = null, preparationProgress = null, failedVoicePackage = null,
                    packNeededFreeBytes = null, deletingVoicePackage = null, pendingMobileDataPack = null,
                    onConfirmMobileData = {}, onDeclineMobileData = {}, hasAcceptedSupertonicTerms = false,
                    previewingVoiceKey = null, isPreviewPlaying = false, isEink = false, onVoiceSelected = {},
                    onDownloadPackage = {}, onUpdatePackage = {}, onDeletePackage = {}, onRetryPackage = {},
                    onCancelPreparation = {}, onAcceptTermsAndDownload = {}, onAcceptTermsAndSelect = {},
                    onPreviewVoice = { _, _ -> }, onStopPreview = {}, onClose = {}, listeningChooser = true,
                )
            }
        }
        val manage = "Other languages and your own voice"
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(manage))
        rule.onNodeWithText(manage).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("NATURAL VOICES").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(manage).assertIsDisplayed()
    }
}
