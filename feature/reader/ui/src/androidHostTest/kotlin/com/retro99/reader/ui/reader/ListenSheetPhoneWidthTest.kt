package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Read aloud report P1 #4: at 320 dp the title stays on one line, no transport label is cut, every control keeps 48 dp. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class ListenSheetPhoneWidthTest {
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

    // Away from the voice, so "Show it on the page" crowds the header as in listen/web-sheet-320.png.
    private val ui = AudioSheetUi(
        isNarration = false,
        chapterLabel = "Chapter 1",
        isAwayFromVoice = true,
        isPlaying = true,
        isLoading = false,
        positionMs = 0,
        totalMs = null,
        sentencePosition = TtsSentencePosition(108, 482),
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

    // One line, not ellipsized, and the whole text inside its box (hasVisualOverflow misfires on wrap-content text).
    private fun assertFits(name: String, layout: TextLayoutResult) {
        assertEquals("$name lines", 1, layout.lineCount)
        assertFalse("$name ellipsized", layout.isLineEllipsized(0))
        assertTrue("$name cut", layout.multiParagraph.intrinsics.maxIntrinsicWidth <= layout.size.width + 1)
    }

    @Test fun titleAndTransportLabelsFitAt320() {
        rule.setContent { ParrotTheme(EmberMode.Night) { ReaderAudioSheet(ui, false, false, actions) } }
        assertFits("title", rule.onNode(hasText("Chapter 1"), useUnmergedTree = true).textLayout())
        assertFits("Show it on the page", rule.onNode(hasText("Show it on the page"), useUnmergedTree = true).textLayout())
        val labels = rule.onAllNodes(hasText("Sentence"), useUnmergedTree = true)
        assertEquals(2, labels.fetchSemanticsNodes().size)
        repeat(2) { index -> assertFits("Sentence label $index", labels[index].textLayout()) }
    }

    // The web's font is wider than the test's: a larger font scale stands in for it, so the labels must shrink, not ellipsize.
    @Test fun transportLabelsShrinkRatherThanCutWhenTheTextIsWider() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                ParrotTheme(EmberMode.Night) { ReaderAudioSheet(ui, false, false, actions) }
            }
        }
        assertFits("title", rule.onNode(hasText("Chapter 1"), useUnmergedTree = true).textLayout())
        val labels = rule.onAllNodes(hasText("Sentence"), useUnmergedTree = true)
        repeat(2) { index -> assertFits("Sentence label $index", labels[index].textLayout()) }
    }

    @Test fun transportControlsKeep48dpAt320() {
        rule.setContent { ParrotTheme(EmberMode.Night) { ReaderAudioSheet(ui, false, false, actions) } }
        listOf("Pause", "Previous sentence", "Next sentence").forEach { name ->
            rule.onNode(hasContentDescription(name)).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
    }
}
