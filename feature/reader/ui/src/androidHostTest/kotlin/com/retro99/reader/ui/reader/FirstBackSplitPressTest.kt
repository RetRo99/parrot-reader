package com.retro99.reader.ui.reader

import android.content.ComponentName
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * QA-BUG-0807 round 3: one Back press is routed as a whole. Key-down and key-up used to be decided separately, so a focus change
 * between them split a press (down to the Activity, up through the view tree, or the reverse) and the Back was lost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirstBackSplitPressTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, BackKeyActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<BackKeyActivity>()

    private companion object {
        val CLOSED_BY_VIEWS = listOf("close")
        val CLOSED_BY_ACTIVITY_LONG = listOf("close")
    }

    private val closed = mutableListOf<String>()
    private lateinit var page: View
    private lateinit var editor: EditText

    private fun setUp() {
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { closed += "close" },
            )
            Column {
                AndroidView(modifier = Modifier.size(100.dp), factory = { ctx ->
                    View(ctx).apply { isFocusable = true; isFocusableInTouchMode = true }.also { page = it }
                })
                AndroidView(modifier = Modifier.size(100.dp), factory = { ctx ->
                    EditText(ctx).also { editor = it }
                })
            }
        }
        focus { page }
    }

    private fun focus(view: () -> View) {
        rule.runOnUiThread { view().requestFocus() }
        rule.waitForIdle()
        rule.runOnUiThread { assertTrue("focus moved, saw ${rule.activity.window.decorView.findFocus()}", view().hasFocus()) }
    }

    private fun send(action: Int, repeat: Int = 0, flags: Int = 0) {
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(0, 0, action, KeyEvent.KEYCODE_BACK, repeat, 0, 0, 0, flags))
        }
        rule.waitForIdle()
    }

    private fun assertOutcome(why: String, closed: List<String>, viaViews: List<String>) {
        assertEquals("$why: closed", closed, this.closed.toList())
        assertEquals("$why: through the views", viaViews, log())
    }

    @Test fun downToTheActivityThenFocusMovesToAnEditorTheUpStillGoesToTheActivity() {
        setUp()
        send(KeyEvent.ACTION_DOWN)
        focus { editor }
        send(KeyEvent.ACTION_UP)

        assertOutcome("the whole press goes to the Activity", listOf("close"), emptyList())
    }

    @Test fun downThroughTheViewsThenFocusMovesToAPlainViewTheUpStillGoesThroughTheViews() {
        focusedEditorFirst()
        send(KeyEvent.ACTION_DOWN)
        focus { page }
        send(KeyEvent.ACTION_UP)

        assertOutcome("the whole press goes through the views", CLOSED_BY_VIEWS, listOf("0/0", "1/0"))
    }

    @Test fun repeatsOfALongPressFollowTheDownEvenAfterFocusMoves() {
        setUp()
        send(KeyEvent.ACTION_DOWN)
        focus { editor }
        send(KeyEvent.ACTION_DOWN, repeat = 1, flags = KeyEvent.FLAG_LONG_PRESS)
        send(KeyEvent.ACTION_UP)

        assertOutcome("repeats and up follow the down", CLOSED_BY_ACTIVITY_LONG, emptyList())
    }

    @Test fun aCancelledUpFollowsTheDownAndTheNextLoneUpFollowsTheCurrentRule() {
        setUp()
        send(KeyEvent.ACTION_DOWN)
        focus { editor }
        send(KeyEvent.ACTION_UP, flags = KeyEvent.FLAG_CANCELED)
        assertOutcome("a cancelled Back does not close", emptyList(), emptyList())

        send(KeyEvent.ACTION_UP)
        assertOutcome("a lone up follows the current rule (editor focused: through the views)", emptyList(), listOf("1/0"))
    }

    @Test fun aDownWhoseUpNeverArrivesDoesNotDecideALoneUpAfterTheWindowLostFocus() {
        setUp()
        send(KeyEvent.ACTION_DOWN)
        focus { editor }
        rule.runOnUiThread { rule.activity.onWindowFocusChanged(false) }
        send(KeyEvent.ACTION_UP)

        assertOutcome("a lone up after focus loss follows the current rule (editor focused: through the views)", listOf("close"), listOf("1/0"))
    }

    @Test fun aDownWhoseUpNeverArrivesDoesNotDecideALoneUpAfterThePause() {
        setUp()
        send(KeyEvent.ACTION_DOWN)
        focus { editor }
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        send(KeyEvent.ACTION_UP)

        assertOutcome("a lone up after a pause follows the current rule (editor focused: through the views)", listOf("close"), listOf("1/0"))
    }

    @Test fun aNewDownReplacesTheChoiceOfAnUnfinishedPress() {
        setUp()
        send(KeyEvent.ACTION_DOWN)
        focus { editor }
        send(KeyEvent.ACTION_DOWN)
        send(KeyEvent.ACTION_UP)

        assertOutcome("the second down was decided with the editor focused", listOf("close"), listOf("0/0", "1/0"))
    }

    private fun log() = rule.activity.viaViewsLog.toList()

    private fun focusedEditorFirst() {
        setUp()
        focus { editor }
    }
}
