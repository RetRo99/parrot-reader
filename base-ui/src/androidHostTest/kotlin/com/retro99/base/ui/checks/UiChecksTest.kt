package com.retro99.base.ui.checks

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.testing.assertFitsScreen
import com.retro99.base.ui.testing.assertFitsScreenInEveryMode
import com.retro99.base.ui.testing.assertRowsActionable
import com.retro99.base.ui.compose.EmberMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.ExternalResource
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiChecksTest {

    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun failure(block: () -> Unit): String {
        val e = runCatching(block).exceptionOrNull()
        assertTrue("expected the check to fail", e is AssertionError)
        return e!!.message.orEmpty()
    }

    private val shortScreen: @androidx.compose.runtime.Composable () -> Unit = {
        Column {
            Text("Title")
            Box(Modifier.testTag("done").clickable {}.fillMaxWidth().height(48.dp)) { Text("Done") }
        }
    }

    @Test
    fun `a screen that fits passes`() {
        assertFitsScreen(bottomActionTag = "done", content = shortScreen)
    }

    @Test
    fun `a screen that scrolls fails and names the scroller`() {
        val message = failure {
            assertFitsScreen {
                Column(Modifier.testTag("steps").verticalScroll(rememberScrollState())) {
                    repeat(40) { Text("Step $it", Modifier.height(48.dp)) }
                }
            }
        }
        assertTrue(message, "steps" in message && "scroll" in message)
    }

    @Test
    fun `a node under the bottom button fails`() {
        val message = failure {
            assertFitsScreen(bottomActionTag = "done") {
                Box {
                    Text("Covered text", Modifier.height(48.dp))
                    Box(Modifier.testTag("done").clickable {}.fillMaxWidth().height(48.dp)) { Text("Done") }
                }
            }
        }
        assertTrue(message, "Covered text" in message)
    }

    @Test
    fun `a button outside the window fails`() {
        val message = failure {
            assertFitsScreen {
                Box(Modifier.offset(y = 760.dp).testTag("late").clickable {}.fillMaxWidth().height(48.dp)) { Text("Late") }
            }
        }
        assertTrue(message, "late" in message)
    }

    @Test
    fun `a screen that fits at one font size fails at 1 point 3`() {
        val tall: @androidx.compose.runtime.Composable () -> Unit = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("body")) {
                // 24 lines of text: they fit the 740dp window at font scale 1.0 and not at 1.3.
                repeat(24) { Text("Line $it", Modifier.fillMaxWidth()) }
            }
        }
        assertFitsScreen(fontScale = 1f, content = tall)
        failure { assertFitsScreen(fontScale = 1.3f, content = tall) }
    }

    @Test
    fun `a root with nothing tagged or clickable fails as nothing to check`() {
        val message = failure { assertFitsScreen { Text("Only text, like a sheet's own window would leave behind") } }
        assertTrue(message, "nothing to check" in message)
    }

    @Test
    fun `every mode check passes for a fitting screen`() {
        assertFitsScreenInEveryMode(bottomActionTag = "done", content = shortScreen)
    }

    private fun rows(row: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { Frame(EmberMode.Night) { Column(Modifier.testTag("list")) { row() } } }
        rule.waitForIdle()
    }

    @Test
    fun `rows with a click and a label pass`() {
        rows { Box(Modifier.clickable {}) { Text("Dropbox") } }
        rule.assertRowsActionable("list")
    }

    @Test
    fun `a row with no click fails and names the row`() {
        rows { Row { Text("Plain text row") } }
        val message = failure { rule.assertRowsActionable("list") }
        assertTrue(message, "Plain text row" in message && "click" in message)
    }

    @Test
    fun `a row with no label fails`() {
        rows { Box(Modifier.testTag("nameless").clickable {}.height(48.dp).fillMaxWidth()) }
        val message = failure { rule.assertRowsActionable("list") }
        assertTrue(message, "label" in message)
    }

    @Test
    fun `a row whose text is cleared fails`() {
        rows { Box(Modifier.clickable {}.clearAndSetSemantics {}) { Text("Hidden") } }
        failure { rule.assertRowsActionable("list") }
    }

    @Test
    fun `a lazy list with a header and a divider passes`() {
        rule.setContent {
            Frame(EmberMode.Night) {
                LazyColumn(Modifier.testTag("list")) {
                    item { Text("Sources", Modifier.semantics { heading() }) }
                    item { Box(Modifier.clickable {}) { Text("Dropbox") } }
                    item { Box(Modifier.height(1.dp).fillMaxWidth()) }
                    item { Box(Modifier.clickable {}) { Text("OPDS") } }
                }
            }
        }
        rule.waitForIdle()
        rule.assertRowsActionable("list")
    }

    @Test
    fun `a text row with no click still fails next to a heading`() {
        rule.setContent {
            Frame(EmberMode.Night) {
                LazyColumn(Modifier.testTag("list")) {
                    item { Text("Sources", Modifier.semantics { heading() }) }
                    item { Text("Plain row") }
                }
            }
        }
        rule.waitForIdle()
        assertTrue("Plain row" in failure { rule.assertRowsActionable("list") })
    }
}
