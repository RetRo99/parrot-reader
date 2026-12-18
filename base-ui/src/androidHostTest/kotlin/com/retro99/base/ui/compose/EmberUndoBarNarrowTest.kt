package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-0167: at 320 dp the bar's message got what the two buttons left and broke mid-word ("Bookma" / "rked"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths: the legacy mode measures every string as nearly nothing
class EmberUndoBarNarrowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    // The test window is 320 px wide (one px a dp), the cover screen's width.
    private fun lines(text: String, width: Int): Int {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.width(width.dp)) {
                    EmberUndoBar(
                        message = "Bookmarked",
                        undoLabel = "Undo",
                        onUndo = {},
                        showBookmarkIcon = true,
                        actionLabel = "Add note",
                        onAction = {},
                    )
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.first().lineCount
    }

    @Test fun theMessageStaysOnOneLineOnTheCoverScreen() = assertEquals(1, lines("Bookmarked", 320))

}
