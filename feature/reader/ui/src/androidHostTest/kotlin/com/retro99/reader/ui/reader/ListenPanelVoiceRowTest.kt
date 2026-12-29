package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.getBoundsInRoot
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.tts.TtsVoice
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2472: starting at the top of Listening keeps the voice row accessible. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class ListenPanelVoiceRowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val actions = AudioSheetActions(
        onDismiss = {}, onStop = {}, onPlayPause = {}, onSeek = {}, onSkipBack = {}, onSkipForward = {},
        onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
        onChangeVoice = {}, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {},
        onCancelSleepTimer = {},
    )

    private fun ui(prepared: PreparedChapterRowState) = AudioSheetUi(
        isNarration = false, chapterLabel = "Chapter 1", isAwayFromVoice = false, isPlaying = false, isLoading = false,
        positionMs = 0, totalMs = null, sentencePosition = TtsSentencePosition(58, 198), speed = 1f, rate = 1f, pitch = 1f,
        voice = TtsVoice(id = "supertonic:4", name = "M5", locale = "en", isNeural = true),
        isVoicePreparing = false, preparationProgress = null, voiceDownloadFailed = false,
        sleepRemainingMs = null, isAudioOnly = false, isEink = false,
        preparedChapter = prepared, hasStarted = true,
    )

    private val fromHere = PreparedChapterRowState.PreparingFromHere(
        startSentenceIndex = 57, readyToIndex = 63, done = 6, total = 198, remainingMs = 20 * 60_000L,
    )

    @Test fun withThePreparationOfferThePanelOpensAtTheTopAndTheVoiceRowIsInsideIt() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = {}, journey = true) {
                    ReaderAudioSheet(ui(fromHere).copy(showChapterPreparationOffer = true, isPlaying = true), false, false, actions)
                }
            }
        }
        rule.waitForIdle()
        val panel = rule.onNode(isDialog()).getBoundsInRoot()
        val title = rule.onNode(hasText("Listening", ignoreCase = true), useUnmergedTree = true).getBoundsInRoot()
        val voice = rule.onNode(hasText("M5 · Natural voice"), useUnmergedTree = true).getBoundsInRoot()
        val change = rule.onNode(hasText("Change"), useUnmergedTree = true).getBoundsInRoot()
        assertTrue("title $title not inside the panel $panel", title.top >= panel.top)
        assertTrue("voice row $voice not inside the panel $panel", voice.top >= panel.top && voice.bottom <= panel.bottom)
        assertTrue("change $change not inside the panel $panel", change.top >= panel.top && change.bottom <= panel.bottom)
    }

    @Test fun preparationRefusalKeepsPlaybackAndRetriesOnlyPreparation() {
        var queueHasRoom by mutableStateOf(false)
        var reason by mutableStateOf(ChapterPreparationFeedback.Reason.QUEUE_FULL)
        var queueOpens = 0
        var preparationRetries = 0
        var playbackChanges = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = {}, journey = true) {
                    ReaderAudioSheet(
                        ui(fromHere).copy(
                            chapterPreparationFeedback = reason,
                            canRetryChapterPreparation = queueHasRoom,
                            isPlaying = true,
                        ),
                        false, false,
                        actions.copy(
                            onSeeChapterAudioQueue = { queueOpens++ },
                            onRetryChapterPreparation = { preparationRetries++ },
                            onPlayPause = { playbackChanges++ },
                            onRetryPlayback = { playbackChanges++ },
                        ),
                    )
                }
            }
        }
        rule.onNode(hasText("The queue is full. Remove one chapter to add this one.")).assertIsDisplayed()
        rule.onNode(hasText("See queue")).performClick()
        rule.runOnIdle {
            assertTrue(queueOpens == 1)
            assertTrue(preparationRetries == 0)
            queueHasRoom = true
        }
        rule.onNode(hasText("Try again")).performClick()
        rule.runOnIdle {
            assertTrue(preparationRetries == 1)
            reason = ChapterPreparationFeedback.Reason.LOW_STORAGE
        }
        rule.onNode(hasText("Not enough space to prepare the next chapter. Free up space and try again.")).assertIsDisplayed()
        rule.onNode(hasText("Try again")).performClick()
        rule.runOnIdle {
            assertTrue(preparationRetries == 2)
            assertTrue(playbackChanges == 0)
        }
    }

    @Test fun listeningNamesTheSameRegionalPhoneVoiceAsTheChooser() {
        val selected = TtsVoice(
            id = "en-GB-SMTf00",
            name = "English (United Kingdom)",
            locale = "eng-x-lvariant-f00",
            regionLabel = "United Kingdom",
        )
        val voices = listOf(selected, selected.copy(id = "en-GB-SMTa00"))
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = {}) {
                    ReaderAudioSheet(ui(fromHere).copy(voice = selected, availableVoices = voices), false, false, actions)
                }
            }
        }
        rule.onNode(hasText("Voice 2"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasText("United Kingdom", substring = true), useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasText("eng-x-lvariant-f00", substring = true), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun chapterAndListeningHeaderStayPinnedInANormalHeightPlayer() {
        showJourneyPlayer()
        rule.onNode(hasText("Stop listening")).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText("Listening", ignoreCase = true)).assertIsDisplayed()
        rule.onNode(hasText("Chapter 1")).assertIsDisplayed()
        rule.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h560dp")
    fun chapterScrollsAndListeningHeaderStaysPinnedInAShortPlayer() {
        showJourneyPlayer()
        rule.onNode(hasText("Chapter 1")).assertIsDisplayed()
        rule.onNode(hasText("Stop listening")).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText("Listening", ignoreCase = true)).assertIsDisplayed()
        rule.onNode(hasText("Chapter 1")).assertIsNotDisplayed()
        rule.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    private fun showJourneyPlayer() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = {}, journey = true) {
                    ReaderAudioSheet(ui(fromHere), false, false, actions)
                }
            }
        }
    }

    @Test fun voicesDimsTheDayPageBehindIt() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    ListenPanel(ListenPanelState.Voice, isEink = false, onBack = {}) {}
                }
            }
        }
        val image = rule.onRoot().captureToImage()
        val pagePixel = image.toPixelMap()[image.width / 2, image.height / 30]
        assertTrue("the page above Voices is still bright: $pagePixel", pagePixel.luminance() < 0.6f)
    }


    @Test fun aNumeralOnlyListeningTitleIsShownAsAChapter() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = {}) {
                    ReaderAudioSheet(ui(fromHere).copy(chapterLabel = "I"), false, false, actions)
                }
            }
        }
        rule.onNode(hasText("Chapter 1"), useUnmergedTree = true).assertIsDisplayed()
    }

}
