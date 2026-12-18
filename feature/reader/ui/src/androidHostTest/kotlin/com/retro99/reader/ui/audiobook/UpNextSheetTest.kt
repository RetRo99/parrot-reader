package com.retro99.reader.ui.audiobook

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.queue.QueuedAudiobook
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Up next queue is usable without dragging: TalkBack moves a book with Move up / Move down and removes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpNextSheetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val first = QueueRowModel(QueuedAudiobook("s", "a"), "Alpha", "Ann")
    private val second = QueueRowModel(QueuedAudiobook("s", "b"), "Beta")
    private val moves = mutableListOf<Pair<Int, Int>>()
    private val removed = mutableListOf<QueuedAudiobook>()
    private var cleared = 0

    private fun sheet(queue: List<QueueRowModel>) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            UpNextSheet(queue, { from, to -> moves += from to to }, { removed += it }, { cleared++ }, {})
        }
    }

    @Test fun eachBookCanMoveUpAndDownWithoutDragging() {
        sheet(listOf(first, second))
        rule.onNodeWithContentDescription("Move Beta up").performClick()
        rule.onNodeWithContentDescription("Move Alpha down").performClick()
        assertEquals(listOf(1 to 0, 0 to 1), moves)
    }

    @Test fun movingPastEitherEndDoesNothing() {
        sheet(listOf(first, second))
        rule.onNodeWithContentDescription("Move Alpha up").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Move Beta down").assertIsNotEnabled()
        assertEquals(emptyList(), moves)
    }

    @Test fun rowsSayTheirPlaceInTheQueue() {
        sheet(listOf(first, second))
        rule.onNode(hasContentDescription("Alpha, position 1 of 2")).assertExists()
        rule.onNode(hasContentDescription("Beta, position 2 of 2")).assertExists()
    }

    @Test fun aBookIsRemovedByItsRemoveButton() {
        sheet(listOf(first, second))
        rule.onNodeWithContentDescription("Remove Beta from the queue").performClick()
        assertEquals(listOf(second.entry), removed)
    }

    @Test fun clearQueueClearsAndAnEmptyQueueExplainsItself() {
        sheet(listOf(first))
        rule.onNodeWithText("Clear queue…").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, cleared)
        rule.onNodeWithText("Clear queue…").performClick()
        rule.onNodeWithText("Clear queue").performClick()
        assertEquals(1, cleared)
    }

    @Test fun anEmptyQueueSaysHowToFillIt() {
        sheet(emptyList())
        rule.onNode(hasText("Books you queue play here", substring = true)).assertExists()
        rule.onAllNodes(SemanticsMatcher("clear button") { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == "Clear queue" } == true })
            .let { assertEquals(0, it.fetchSemanticsNodes().size) }
    }

    private fun liveRegionSaying(text: String) = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasText(text)

    @Test fun movingABookSaysItsNewPlaceToTalkBack() {
        var queue by mutableStateOf(listOf(first, second))
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                UpNextSheet(
                    queue,
                    { from, to -> queue = queue.toMutableList().apply { add(to, removeAt(from)) } },
                    {}, {}, {},
                )
            }
        }
        rule.onAllNodes(liveRegionSaying("Alpha, position 2 of 2")).assertCountEquals(0)
        rule.onNodeWithContentDescription("Move Alpha down").performClick()
        rule.waitForIdle()
        rule.onNode(liveRegionSaying("Alpha, position 2 of 2")).assertExists()
        rule.onNodeWithContentDescription("Move Alpha up").performClick()
        rule.waitForIdle()
        rule.onNode(liveRegionSaying("Alpha, position 1 of 2")).assertExists()
    }
}

/** Real font metrics (native graphics) are needed to see clipped text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UpNextNarrowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** QA-BUG-2312: Browse library and Done share one row; at 320 dp wide and 1.5x text neither label is cut off. */
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun theEmptyFooterLabelsAreNotClippedAtNarrowWidthAndLargeText() {
        val density = androidx.compose.ui.unit.Density(RuntimeEnvironment.getApplication().resources.displayMetrics.density, fontScale = 1.5f)
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
                ParrotTheme(EmberMode.Day) { UpNextSheet(emptyList(), { _, _ -> }, {}, {}, {}) }
            }
        }
        listOf("Done").forEach { label ->
            val node = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            rule.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results) }
            val layout = results.single()
            assertTrue((0 until layout.lineCount).none { layout.isLineEllipsized(it) }, "$label is cut off with an ellipsis")
            assertTrue(layout.size.width <= layout.layoutInput.constraints.maxWidth, "$label is wider than its box")
            assertTrue(layout.lineCount <= 2, "$label wraps over ${layout.lineCount} lines")
        }
    }

}
