package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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

/**
 * dfix-audit-held-2 rounds 1 and 2: the reader banners' Ember buttons stay whole at 320dp, 720dp and 1000dp
 * wide, at normal and at double font size: inside the bar, not over each other, labels within the line limit
 * the test gives (the longest one wraps at 320dp), side by side only where they fit, right-aligned always.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp")
class ReaderBannerActionsFitTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    // The longest pack name with a three-digit size.
    private val voice = TtsVoice(
        id = "supertonic:F1", name = "F1", locale = "en", isNeural = true, isDownloaded = false,
        downloadSizeBytes = 999L * 1024 * 1024,
    )

    private var widthDp = 320

    private fun show(fontScale: Float, width: Int = 320, content: @Composable () -> Unit) = rule.setContent {
        widthDp = width
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
            ParrotTheme(EmberMode.Day) { Box(Modifier.width(width.dp)) { content() } }
        }
    }

    private fun SemanticsNodeInteraction.lines(): TextLayoutResult {
        val layout = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        return layout.first()
    }

    /**
     * [maxLines]: the longest label ("Download Supertonic 3 · 999 MB") is wider than the 280dp inside the bar, so it
     * may take two lines in its button; short ones stay on one line at normal size.
     * No didOverflowWidth check: in Robolectric the text's measured width and its painted width differ, so it
     * reports overflow for a plain "Retry" too. Bounds, overlap and line count are the reliable signals.
     */
    private fun assertFit(labels: List<String>, maxLines: (String) -> Int = { 1 }) {
        val width = widthDp * RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val bounds = mutableListOf<Pair<String, Rect>>()
        for (label in labels) {
            val node = rule.onNodeWithText(label)
            val rect = node.fetchSemanticsNode().boundsInRoot
            bounds += label to rect
            assertTrue("$label inside the bar: $rect of $width", rect.left >= 0f && rect.right <= width + 0.5f)
            val text = rule.onNodeWithText(label, useUnmergedTree = true).lines()
            assertTrue("$label on ${maxLines(label)} line(s), was ${text.lineCount}", text.lineCount <= maxLines(label))
        }
        for (i in bounds.indices) for (j in i + 1 until bounds.size) {
            val a = bounds[i].second
            val b = bounds[j].second
            assertTrue("${bounds[i].first} overlaps ${bounds[j].first}: $a $b", !a.overlaps(b))
        }
    }

    private fun missingVoice(fontScale: Float, width: Int = 320) {
        show(fontScale, width) { TtsVoiceMissingBar("Supertonic 3", voice, {}, {}, {}) }
        val labels = listOf("Download Supertonic 3 · 999 MB", "Pick another voice", "Close")
        assertFit(labels, maxLines = { if (width > 320 || !it.startsWith("Download")) 1 else if (fontScale > 1f) 3 else 2 })
        // Right-aligned in the row and in the stack: the actions never jump sides at the breakpoint.
        val rects = labels.map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        // A snackbar is at most 600dp wide.
        val right = minOf(widthDp, 600) * RuntimeEnvironment.getApplication().resources.displayMetrics.density
        assertTrue("last action ends at the right edge: ${rects.last()}", right - rects.last().right <= 16f)
        if (width >= 1000) assertTrue("one row: $rects", rects.all { it.top == rects.first().top })
    }

    @Test fun missingVoiceActionsFitAt320dpNormalFont() = missingVoice(1f)

    @Test fun missingVoiceActionsFitAt320dpDoubleFont() = missingVoice(2f)

    @Config(qualifiers = "w720dp-h640dp")
    @Test fun missingVoiceActionsFitAt720dpDoubleFont() = missingVoice(2f, 720)

    @Config(qualifiers = "w1000dp-h640dp")
    @Test fun missingVoiceActionsAreOneRowAt1000dpNormalFont() = missingVoice(1f, 1000)

    private fun retry(fontScale: Float) {
        show(fontScale) { PositionSaveFailedSnackbar(true, {}) }
        assertFit(listOf("Retry"))
    }

    @Test fun saveRetryFitsAt320dpNormalFont() = retry(1f)

    @Test fun saveRetryFitsAt320dpDoubleFont() = retry(2f)
}
