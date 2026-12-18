package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.testing.textShownInSessionReplay
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/**
 * Every window Ember opens (a menu, a tooltip, a popover, the wide dialog frame) shows no text in a session recording
 * when it opens under the reader or the audiobook player (LocalReplayHidesWindows on), the way sheets and dialogs do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WindowsReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun underTheReader(content: @Composable () -> Unit) = rule.setContent {
        ParrotTheme(EmberMode.Day) { CompositionLocalProvider(LocalReplayHidesWindows provides true) { content() } }
    }

    private fun roots() = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()

    private fun allText(): List<String> {
        fun walk(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::walk)
        return roots().flatMap(::walk)
    }

    private fun assertNoTextInTheClear(window: String, mustShow: String) {
        rule.waitForIdle()
        assertTrue(mustShow in allText(), "$window should show \"$mustShow\" or this test proves nothing; shows ${allText()}")
        val clear = roots().flatMap { it.textShownInSessionReplay() }
        assertTrue(clear.isEmpty(), "$window text in the clear: $clear")
    }

    @Test
    fun aDropdownMenuShowsNoTextInARecording() {
        underTheReader {
            EmberDropdownMenu(expanded = true, onDismissRequest = {}) {
                DropdownMenuItem(text = { Text("Chapter of Secret Arrival") }, onClick = {})
            }
        }
        assertNoTextInTheClear("dropdown menu", "Chapter of Secret Arrival")
    }

    @Test
    fun aToolbarTooltipShowsNoTextInARecording() {
        underTheReader { TooltipIconButton("Bookmarks of Secret Book", Icons.Default.Search, {}) }
        rule.onNode(hasContentDescription("Bookmarks of Secret Book")).performTouchInput { longClick() }
        assertNoTextInTheClear("tooltip", "Bookmarks of Secret Book")
    }

    @Test
    fun aPopoverShowsNoTextInARecording() {
        underTheReader { Box { EmberPopover(onDismiss = {}, title = "Popover of Secret Book") { Text("Body of Secret Book") } } }
        assertNoTextInTheClear("popover", "Body of Secret Book")
    }

    @Test
    fun anAnchoredMenuShowsNoTextInARecording() {
        underTheReader { Box { EmberAnchoredMenu(onDismiss = {}) { EmberMenuItem("Item of Secret Book", onClick = {}) } } }
        assertNoTextInTheClear("anchored menu", "Item of Secret Book")
    }

    @Test
    fun theWideDialogFrameShowsNoTextInARecording() {
        underTheReader { Box { EmberDialogFrame(onDismiss = {}) { Text("Sheet of Secret Book") } } }
        assertNoTextInTheClear("dialog frame", "Sheet of Secret Book")
    }
}
