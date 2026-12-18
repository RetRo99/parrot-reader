package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-0316: at the largest text size the Listening sheet wraps its text, never cuts it with an ellipsis (WCAG 1.4.4). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class ListenSheetLargestTextTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            // The sheet is a window of its own, which takes the system's font scale, not one provided around it.
            RuntimeEnvironment.setFontScale(3.1f)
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

    private val ui = AudioSheetUi(
        isNarration = false,
        chapterLabel = "Piling up the fire. CHAPTER III",
        isAwayFromVoice = false,
        isPlaying = false,
        isLoading = false,
        positionMs = 0,
        totalMs = null,
        sentencePosition = TtsSentencePosition(29, 340),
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

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single()
    }

    @Test fun chapterNameAndVoiceNameAreNotCutAtTheLargestTextSize() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) { ReaderAudioSheet(ui, false, false, actions) }
        }
        rule.onAllNodes(hasText(ui.chapterLabel) and isHeading(), useUnmergedTree = true).assertCountEquals(1)
        listOf(ui.chapterLabel, "Built-in voice").forEach { text ->
            val layout = rule.onNode(hasText(text), useUnmergedTree = true).textLayout()
            val ellipsized = (0 until layout.lineCount).any(layout::isLineEllipsized)
            assertFalse("$text ellipsized", ellipsized)
        }
        rule.onNode(hasContentDescription("Play")).performScrollTo().assertIsDisplayed()
    }
}
