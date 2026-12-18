package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * While reading is on and the next sentence is being made (D1, RA-1), the play/pause button
 * shows Pause, stays pressable, says reading continues shortly and shows a busy ring.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadAloudWaitingButtonTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private var presses = 0

    private val actions = AudioSheetActions(
        onDismiss = {}, onStop = {}, onPlayPause = { presses++ }, onSeek = {}, onSkipBack = {}, onSkipForward = {},
        onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
        onChangeVoice = {}, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {},
        onCancelSleepTimer = {}, onPrepareChapter = {}, onCancelChapterPreparation = {},
        onDeletePreparedChapter = {},
    )

    /** What the view model feeds the sheet in a wait: on ([isReadingOn]) and busy ([isAwaitingAudio]). */
    private val waiting = AudioSheetUi(
        isNarration = false,
        chapterLabel = "Arrival",
        isPlaying = true,
        isLoading = true,
        positionMs = 0,
        totalMs = null,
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

    private val busyRing = SemanticsMatcher.expectValue(
        SemanticsProperties.ProgressBarRangeInfo,
        ProgressBarRangeInfo.Indeterminate,
    )

    @Test fun listenSheetShowsAPressablePauseWithABusyRing() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderAudioSheet(waiting, false, false, actions) }
        }
        rule.mainClock.advanceTimeBy(400)
        rule.onNode(hasContentDescription(WAITING_LABEL), useUnmergedTree = true)
            .assertExists()
        rule.onNode(busyRing, useUnmergedTree = true).assertExists()
        rule.onNode(hasContentDescription(WAITING_LABEL)).assertIsEnabled().assertHasClickAction().performClick()
        assertEquals(1, presses, "a press in the wait did not reach play/pause")
    }

    @Test fun miniPlayerShowsAPressablePauseWithABusyRing() {
        val nowPlaying = NowPlayingUi(
            isNarration = false, title = "Arrival", subtitle = "Voice", miniLabel = "Voice", stripLabel = "",
            progress = 0.1f, isPlaying = true, isLoading = true, description = "Arrival",
        )
        rule.setContent {
            ParrotTheme(EmberMode.Day) { ReaderMiniPlayer(nowPlaying, {}, { presses++ }) }
        }
        rule.mainClock.advanceTimeBy(400)
        rule.onNode(busyRing, useUnmergedTree = true).assertExists()
        rule.onNode(hasContentDescription(WAITING_LABEL)).assertIsEnabled().performClick()
        assertEquals(1, presses, "a press in the wait did not reach play/pause")
    }

    private companion object {
        const val WAITING_LABEL = "Pause. Reading continues shortly"
    }
}
