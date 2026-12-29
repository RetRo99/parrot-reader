package com.retro99.reader.ui.reader

import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isDialog
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What TalkBack is told by the Listening sheet (RA-13, RA-14; Read aloud report P1 #5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderAudioSheetA11yTest {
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
        onCancelSleepTimer = {}, onPrepareChapter = {}, onCancelChapterPreparation = {},
        onDeletePreparedChapter = {},
    )

    private fun sheet(narration: Boolean) = AudioSheetUi(
        isNarration = narration,
        chapterLabel = "Arrival",
        isPlaying = false,
        hasStarted = true,
        isLoading = false,
        positionMs = 60_000,
        totalMs = 600_000,
        sentencePosition = TtsSentencePosition(3, 30),
        speed = 1f,
        rate = 1f,
        pitch = 1f,
        voice = null,
        isVoicePreparing = false,
        preparationProgress = null,
        voiceDownloadFailed = false,
        sleepRemainingMs = null,
        isAudioOnly = false,
        isEink = false,
    )

    @Test fun underlyingReaderActionsLeaveTheSemanticsTreeWhilePanelIsOpen() {
        var open by mutableStateOf(false)
        rule.setContent {
            Box(Modifier.listenPanelBackground(open)) {
                TextButton(onClick = {}) { Text("Underlying reader action") }
            }
        }
        rule.onNode(hasText("Underlying reader action")).assertExists()
        rule.runOnIdle { open = true }
        rule.onNode(hasText("Underlying reader action")).assertDoesNotExist()
        rule.runOnIdle { open = false }
        rule.onNode(hasText("Underlying reader action")).assertExists()
    }

    @Test fun chapterPreparationOfferShowsOnlyWhenEligibleAndKeepsTransportAvailable() {
        var offer by mutableStateOf(false)
        val answers = mutableListOf<Boolean>()
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(
                    sheet(false).copy(isPlaying = true, showChapterPreparationOffer = offer),
                    false, false,
                    actions.copy(onAnswerChapterPreparationOffer = { answers.add(it) }),
                )
            }
        }
        rule.onNode(hasText("Prepare the next chapter for smoother playback?")).assertDoesNotExist()
        rule.runOnIdle { offer = true }
        rule.onNode(hasText("Prepare the next chapter for smoother playback?")).assertExists()
        rule.onNode(hasContentDescription("Pause")).assertExists()
        rule.onNode(hasText("Prepare chapter")).performScrollTo().performClick()
        rule.onNode(hasText("Keep listening")).performScrollTo().performClick()
        assertEquals(listOf(true, false), answers)
    }

    @Test fun panelTitleIsAHeading() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = false), false, false, actions) }
        }
        rule.onNode(hasText("Arrival").and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))).assertExists()
    }

    @Test fun pagesShareOneInPlaceDialogAndBackReturnsBeforeClosing() {
        var page by mutableStateOf(ListenPanelState.Listen)
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ListenPanel(page, isEink = true, onBack = { page = page.back() }) {
                    if (page == ListenPanelState.Voice) {
                        ReaderSheet(false, { page = page.back() }, null) {
                            Text("Voices", Modifier.semantics { heading() }.listenPanelTitleFocus())
                            TextButton(onClick = { page = page.back() }) { Text("Back") }
                            TextButton(onClick = { page = page.close() }) { Text("Close") }
                        }
                    } else ReaderAudioSheet(sheet(false), false, false, actions.copy(
                        onChangeVoice = { page = page.voice() }, onDismiss = { page = page.close() },
                    ))
                }
            }
        }
        rule.onAllNodes(isDialog()).assertCountEquals(1)
        rule.onNode(hasText("Arrival")).assertIsFocused()
        rule.onNode(hasText("Change")).performScrollTo().performClick()
        rule.onAllNodes(isDialog()).assertCountEquals(1)
        rule.onNode(hasText("Voices")).assertIsFocused()
        rule.onNode(hasContentDescription("Play")).assertDoesNotExist()
        rule.onNode(hasText("Back")).performClick()
        rule.onAllNodes(isDialog()).assertCountEquals(1)
        rule.onNode(hasText("Arrival")).assertIsFocused()
        rule.onNode(hasContentDescription("Close")).performClick()
        rule.onAllNodes(isDialog()).assertCountEquals(0)
        assertEquals(ListenPanelState.Closed, page)
    }

    @Test fun narrationSeekBarHasANameAndSaysTheTimes() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = true), true, false, actions) }
        }
        rule.onNode(hasContentDescription("Position in chapter"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1:00 of 10:00"))
    }

    @Test fun sentenceSkipsAreNamedApart() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = false), false, false, actions) }
        }
        rule.onNode(hasContentDescription("Previous sentence")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))
        rule.onNode(hasContentDescription("Next sentence")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))
    }

    @Test fun backToTheVoiceShowsOnlyAwayFromTheVoiceAndGoesBack() {
        var backs = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(sheet(narration = false).copy(isAwayFromVoice = true, isPlaying = true), false, false, actions.copy(onBackToVoice = { backs++ }))
            }
        }
        rule.onNode(hasText("Show it on the page")).performClick()
        assertEquals(1, backs)
    }

    @Test fun noReturnActionWhenThePageFollowsTheVoice() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = false), false, false, actions) }
        }
        rule.onNode(hasText("Show it on the page")).assertDoesNotExist()
    }
    @Test fun speedMenuSelectsTheRateAndPitchMovesToMore() {
        var rate = 1.2f
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(sheet(false).copy(rate = rate), false, false, actions.copy(onRate = { rate = it }))
            }
        }
        rule.onNode(hasText("Speed 1.2×")).performScrollTo().performClick()
        rule.onNode(hasText("1.25×")).performClick()
        assertEquals(1.25f, rate)
        rule.onNode(hasText("More listening options")).performScrollTo().performClick()
        listOf("Lower pitch", "Higher pitch").forEach { name ->
            rule.onAllNodes(hasContentDescription(name)).assertCountEquals(1)
        }
    }

    @Test fun changingTheStartUpdatesTheExcerptAndWaitsForPlay() {
        val page = "Alice looked around her."
        val chapter = "She fell into a deep well."
        var previewed: ListeningStartPoint? = null
        var played: ListeningStartPoint? = null
        val idle = sheet(false).copy(
            hasStarted = false,
            listeningPreview = ListeningPreview(pageExcerpt = page, chapterExcerpt = chapter),
        )
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(
                    idle, false, false,
                    actions.copy(onPlayFrom = { played = it }, onPreviewStart = { previewed = it }),
                )
            }
        }
        rule.onNode(hasText("Starts here")).assertExists()
        rule.onNode(hasText(page)).assertExists()
        rule.onNode(hasText("Stop listening")).assertDoesNotExist()
        rule.onNode(hasText("Start at the beginning of the chapter")).performClick()
        rule.onNode(hasText(chapter)).assertExists()
        assertEquals(ListeningStartPoint.CHAPTER_START, previewed)
        assertEquals(null, played)
        rule.onNode(hasContentDescription("Play")).performScrollTo().performClick()
        assertEquals(ListeningStartPoint.CHAPTER_START, played)
    }

    @Test fun unalignedNarrationShowsAudioTimeWithoutThePageChoice() {
        var played: ListeningStartPoint? = null
        val idle = sheet(true).copy(
            hasStarted = false,
            listeningPreview = ListeningPreview(pageExcerpt = "An excerpt on the page."),
        )
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(idle, true, true, actions.copy(onPlayFrom = { played = it }))
            }
        }
        rule.onNode(hasText("Starts at 1:00 · Arrival")).assertExists()
        rule.onNode(hasText("An excerpt on the page.")).assertDoesNotExist()
        rule.onNode(hasText("The page you’re on")).assertDoesNotExist()
        rule.onNode(hasText("Start at the beginning of the chapter")).assertDoesNotExist()
        rule.onNode(hasContentDescription("Back 10 seconds")).assertExists()
        rule.onNode(hasContentDescription("Forward 10 seconds")).assertExists()
        rule.onNode(hasContentDescription("Play")).performScrollTo().performClick()
        assertEquals(ListeningStartPoint.LAST_LISTENING_PLACE, played)
    }

    @Test fun sleepMenuPassesTheSelectedDurationToPlayback() {
        var duration: Long? = null
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ReaderAudioSheet(
                    sheet(false), false, false,
                    actions.copy(onStartSleepTimer = { duration = it }),
                )
            }
        }
        rule.onNode(hasText("Sleep timer · Off")).performScrollTo().performClick()
        rule.onNode(hasText("30 min")).performClick()
        assertEquals(1_800_000L, duration)
    }

    @Test fun sentencePositionIsARangeNamedForWhatItMeasures() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = false), false, false, actions) }
        }
        rule.onNode(hasContentDescription("Position in chapter"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.1f, 0f..1f)))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Sentence 3 of 30"))
    }

    @Test fun narrationSeekBarIsARange() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = true), true, false, actions) }
        }
        rule.onNode(hasContentDescription("Position in chapter"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
    }

    @Test fun playAndPauseAreAnnounced() {
        var ui by mutableStateOf(sheet(narration = false))
        rule.setContent { ParrotTheme(EmberMode.Day) { ReaderAudioSheet(ui, false, false, actions) } }
        // Opening the sheet says nothing of its own.
        rule.onNode(announcement("Paused")).assertDoesNotExist()
        ui = ui.copy(isPlaying = true)
        rule.onNode(announcement("Now playing")).assertExists().assertHasRoomOnScreen()
        ui = ui.copy(isPlaying = false)
        rule.onNode(announcement("Paused")).assertExists()
    }

    @Test fun sleepTimerSetAndCancelAreAnnounced() {
        var ui by mutableStateOf(sheet(narration = false).copy(sleepRemainingMs = 900_000, sleepChosenMs = 900_000))
        rule.setContent { ParrotTheme(EmberMode.Day) { ReaderAudioSheet(ui, false, false, actions) } }
        // A running timer is not announced when the sheet opens, nor while it counts down.
        rule.onNode(announcement("Sleep timer set: 15 min")).assertDoesNotExist()
        ui = ui.copy(sleepRemainingMs = 899_000)
        rule.onNode(announcement("Sleep timer set: 15 min")).assertDoesNotExist()
        ui = ui.copy(sleepRemainingMs = null, sleepChosenMs = null)
        rule.onNode(announcement("Sleep timer off")).assertExists().assertHasRoomOnScreen()
        ui = ui.copy(sleepRemainingMs = 1_800_000, sleepChosenMs = 1_800_000)
        rule.onNode(announcement("Sleep timer set: 30 min")).assertExists()
    }

    @Test fun eachControlAppearsOnceInTheSheet() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = false), false, false, actions) }
        }
        listOf("Play", "Previous sentence", "Next sentence")
            .forEach { name -> rule.onAllNodes(hasContentDescription(name)).assertCountEquals(1) }
        rule.onAllNodes(hasText("Stop listening")).assertCountEquals(1)
    }

    // QA-BUG-2301 2302: Play, the voice and the sleep timer first; the rare options sit behind one row.
    @Test fun rareListeningOptionsSitBehindOneMoreRow() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(sheet(narration = false).copy(pronunciationCount = 2), false, false, actions) }
        }
        rule.onAllNodes(hasText("Sleep timer", substring = true, ignoreCase = true)).assertCountEquals(1)
        rule.onAllNodes(hasText("Bookmark this sentence")).assertCountEquals(0)
        rule.onAllNodes(hasText("Pronunciation fixes")).assertCountEquals(0)
        rule.onNode(hasText("More listening options")).performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed")).performClick()
        rule.waitForIdle()
        rule.onNode(hasText("More listening options").and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))).assertExists()
        rule.onNode(hasContentDescription("Play")).assertDoesNotExist()
        rule.onAllNodes(hasText("Bookmark this sentence")).assertCountEquals(1)
        rule.onAllNodes(hasText("Pronunciation fixes")).assertCountEquals(1)
    }

    // QA-BUG-1195: the sentence line is empty at a chapter change; the button below must not move.
    @Test fun stopListeningStaysPutWhenTheSentenceLineGoesAtAChapterChange() {
        var ui by mutableStateOf(sheet(narration = false))
        rule.setContent { ParrotTheme(EmberMode.Day) { ReaderAudioSheet(ui, false, false, actions) } }
        val before = rule.onNode(hasText("Stop listening")).fetchSemanticsNode().positionInRoot.y
        ui = ui.copy(sentencePosition = null)
        rule.waitForIdle()
        val after = rule.onNode(hasText("Stop listening")).fetchSemanticsNode().positionInRoot.y
        assertEquals(before, after, 0.5f)
    }

    // Android leaves a node with no size out of what TalkBack sees, live region and all.
    private fun SemanticsNodeInteraction.assertHasRoomOnScreen() = apply {
        val size = fetchSemanticsNode().size
        assertTrue("announcement box is ${size.width}x${size.height}", size.width > 0 && size.height > 0)
    }

    private fun announcement(text: String) =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion).and(hasContentDescription(text))
}
