package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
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

/** QA-BUG-2292 and 2379: sideways the reader's bottom controls are one short band with no slider a tap could land on. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land-mdpi")
class ReaderBandPanelTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(band: Boolean) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            ReaderReadingPanel(
                dock = null, isEink = false, onContents = {}, onSearch = {}, onPlay = {}, onOpenListen = {}, onFix = {}, onDisplay = {},
                onSeek = {}, scrubber = ScrubberUi(0.4f, "Page 3 of 9", "10 min left", "40 percent"), onAsk = {}, band = band,
            )
        }
    }

    @Test fun theBandHasNoSliderAndKeepsTheFourTools() {
        show(band = true)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).assertCountEquals(0)
        listOf("Contents", "Search", "Display").forEach { rule.onNode(hasContentDescription(it, substring = true)).assertExists() }
    }

    @Test fun theBandIsNoTallerThanSeventyTwoDpAndAFewMore() {
        show(band = true)
        val height = rule.onRoot().fetchSemanticsNode().boundsInRoot.height / rule.density.density
        assertTrue("the band is $height dp high", height <= 80f)
    }

    @Test fun theStackedPanelStillHasItsSlider() {
        show(band = false)
        assertTrue(rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).fetchSemanticsNodes().isNotEmpty())
    }
}

