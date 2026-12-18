package com.retro99.base.ui.testing

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.retro99.base.ui.compose.EmberMode
import org.robolectric.RuntimeEnvironment

/**
 * Renders [content] in a [widthDp] x [heightDp] window at [fontScale] and throws an AssertionError naming the
 * node when the screen does not fit: a vertical scroller that can scroll, a tagged or clickable node outside
 * the window, or (with [bottomActionTag]) a text, tagged or clickable node under the bottom action.
 * Call inside a Robolectric test (`@RunWith(RobolectricTestRunner::class)`, `@Config(sdk = [34])`).
 */
@OptIn(ExperimentalTestApi::class)
fun assertFitsScreen(
    widthDp: Int = 360,
    heightDp: Int = 740,
    fontScale: Float = 1f,
    bottomActionTag: String? = null,
    mode: EmberMode = EmberMode.Night,
    /** Tags of scrollers that scroll by design inside the screen (a passage that follows the sentence being read): they may scroll. */
    innerScrollTags: Set<String> = emptySet(),
    content: @Composable () -> Unit,
) {
    prepareWindow("w${widthDp}dp-h${heightDp}dp-port-xxhdpi")
    val problems = mutableListOf<String>()
    runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { Frame(mode, content) }
        }
        waitForIdle()
        val root = onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val window = root.rect()
        val nodes = root.allNodes()
        if (nodes.none { it.tag() != null || it.clickable() }) {
            problems += "nothing to check: no tagged or clickable node. Sheets and dialogs draw in their own window; test the sheet's content composable directly"
        }
        nodes.forEach { n ->
            val scroll = n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            if (scroll != null && scroll.maxValue() > 0.5f && n.tag() !in innerScrollTags) problems += "${n.describe()} can scroll: its content is taller than its ${heightDp}dp window"
        }
        // What an inner scroller holds is clipped by design, so only the scroller itself is checked.
        val inScroller = nodes.filter { it.tag() in innerScrollTags }.flatMap { s -> s.allNodes().drop(1).map { it.id } }.toSet()
        nodes.filter { it.id !in inScroller && it.layoutInfo.isPlaced && (it.tag() != null || it.clickable()) }.forEach { n ->
            val b = n.rect()
            if (b.left < window.left - 1f || b.top < window.top - 1f || b.right > window.right + 1f || b.bottom > window.bottom + 1f) {
                problems += "${n.describe()} lies outside the ${widthDp}x${heightDp}dp window"
            }
        }
        if (bottomActionTag != null) {
            val action = onNodeWithTag(bottomActionTag, useUnmergedTree = true).fetchSemanticsNode()
            val inAction = action.allNodes().map { it.id }.toSet()
            val ancestors = generateSequence(action.parent) { it.parent }.map { it.id }.toSet()
            nodes.filter { it.id !in inAction && it.id !in ancestors && it.id !in inScroller && it.isPlaced() && (it.label() != null || it.clickable() || it.tag() != null) }
                .forEach { n -> if (n.rect().overlaps(action.rect())) problems += "${n.describe()} is under the bottom action \"$bottomActionTag\"" }
        }
    }
    if (problems.isNotEmpty()) {
        throw AssertionError("Screen does not fit ${widthDp}x${heightDp}dp at font scale $fontScale in $mode:\n" + problems.distinct().joinToString("\n"))
    }
}

/** [assertFitsScreen] in Night, Day and E-ink. */
fun assertFitsScreenInEveryMode(
    widthDp: Int = 360,
    heightDp: Int = 740,
    fontScale: Float = 1f,
    bottomActionTag: String? = null,
    content: @Composable () -> Unit,
) = EmberMode.entries.forEach { assertFitsScreen(widthDp, heightDp, fontScale, bottomActionTag, it, content = content) }

/**
 * Throws an AssertionError naming the row when a direct row of the node tagged [containerTag] has no
 * click or toggle action (in itself or its descendants), or no text or content description a screen reader reads.
 */
fun SemanticsNodeInteractionsProvider.assertRowsActionable(containerTag: String) {
    val container = onNodeWithTag(containerTag).fetchSemanticsNode()
    // Headings, dividers and spacers (no text, description or action) are not rows.
    val rows = container.children.filterNot { it.config.contains(SemanticsProperties.Heading) || (it.label() == null && !it.clickable() && it.allNodes().none { n -> n.label() != null || n.clickable() }) }
    if (rows.isEmpty()) throw AssertionError("\"$containerTag\" has no rows")
    val problems = rows.flatMapIndexed { i, row ->
        val all = row.allNodes()
        buildList {
            if (all.none { it.clickable() || it.config.contains(SemanticsProperties.ToggleableState) }) add("no click or toggle action")
            if (all.none { it.label() != null }) add("no label (text or content description)")
        }.map { "row $i (${row.describe()}) has $it" }
    }
    if (problems.isNotEmpty()) throw AssertionError("Rows of \"$containerTag\" are not actionable:\n" + problems.joinToString("\n"))
}

private fun SemanticsNode.allNodes(): List<SemanticsNode> = listOf(this) + children.flatMap { it.allNodes() }
// boundsInRoot is clipped to the window, which would hide a node pushed past its edge.
private fun SemanticsNode.rect() = Rect(layoutInfo.coordinates.positionInRoot(), size.toSize())
private fun SemanticsNode.isPlaced() = layoutInfo.isPlaced && size.width > 0 && size.height > 0
private fun SemanticsNode.clickable() = config.contains(SemanticsActions.OnClick)
private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)
private fun SemanticsNode.label(): String? =
    config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }?.takeIf { it.isNotBlank() }
        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()?.takeIf { it.isNotBlank() }

private fun SemanticsNode.describe(): String =
    listOfNotNull(tag()?.let { "tag \"$it\"" }, label()?.let { "\"${it.take(40)}\"" }).ifEmpty { listOf("node #$id") }.joinToString(" ")

private fun Rect.overlaps(o: Rect) = minOf(right, o.right) - maxOf(left, o.left) > 1f && minOf(bottom, o.bottom) - maxOf(top, o.top) > 1f
