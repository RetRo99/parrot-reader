package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.model.PositionUiModel
import androidx.compose.ui.unit.dp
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

/** R3 round 1, item 4: at twice the text size on a phone the Back and Forward chips both fit on screen, wrapped, never cut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class ReturnChipsLargestTextTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            RuntimeEnvironment.setFontScale(2f)
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun point(position: Int) = ReturnPoint(
        PositionUiModel(
            createdAt = null, href = "ch.xhtml", type = "application/xhtml+xml", title = null, progression = 0.0,
            position = position, totalProgression = null, chapterIndex = null, totalChapters = null,
        ),
        JumpKind.CONTENTS,
    )

    @Test fun bothChipsFitAndNothingIsCut() {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                ReturnChips(ReturnHistory(back = listOf(point(1283)), forward = listOf(point(1291))), length = null, onBack = {}, onForward = {}, horizontalInset = 24.dp)
            }
        }
        val chips = rule.onAllNodes(hasText("page", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("both chips are on screen", 2, chips.size)
        val screenWidth = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        chips.forEach { node ->
            assertTrue("a chip runs off the screen: ${node.boundsInRoot}", node.boundsInRoot.right <= screenWidth + 0.5f)
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
            val layout = results.single()
            assertFalse("a chip is cut with an ellipsis", (0 until layout.lineCount).any(layout::isLineEllipsized))
        }
    }
}
