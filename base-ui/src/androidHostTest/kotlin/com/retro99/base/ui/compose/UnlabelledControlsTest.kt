package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
 * QA-BUG-0149: a screen reader reads a control with no text and no description as just "button"
 * (VoiceOver did for every sheet's drag handle). Walks the semantics tree and fails on any clickable
 * that has neither.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnlabelledControlsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aBottomSheetHasNoUnlabelledControl() = check(EmberMode.Night)

    @Test
    fun anEinkBottomSheetHasNoUnlabelledControl() = check(EmberMode.Eink)

    private fun check(mode: EmberMode) {
        compose.setContent { ParrotTheme(mode) { Sheet() } }
        compose.waitForIdle()
        compose.assertEveryClickableIsLabelled("sheet in $mode")
    }

    @Test
    fun theSheetHandleDoesWhatItsNameSays() {
        var closed = false
        compose.setContent { ParrotTheme(EmberMode.Night) { EmberBottomSheet(onDismiss = { closed = true }) { Text("Sheet body") } } }
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Close") and androidx.compose.ui.test.hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue("the handle named Close did not close the sheet", closed)
    }

    @Test
    fun draggingTheSheetDownStillDismissesIt() {
        var closed = false
        compose.setContent { ParrotTheme(EmberMode.Night) { EmberBottomSheet(onDismiss = { closed = true }) { Text("Sheet body") } } }
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasText("Sheet body")).performTouchInput { swipe(start = center, end = center.copy(y = center.y + 1500f), durationMillis = 120) }
        compose.waitForIdle()
        assertTrue("dragging the sheet down did not dismiss it", closed)
    }

    @Test
    fun chipsAndTopBarsHaveNoUnlabelledControl() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                androidx.compose.foundation.layout.Column {
                    EmberTopBar(title = "Contents", onBack = {})
                    EmberChip(label = "Fantasy", selected = false, onClick = {})
                    EmberChip(label = "Monospace", selected = true, onClick = {})
                }
            }
        }
        compose.assertEveryClickableIsLabelled("top bar and chips")
    }

    @Composable
    private fun Sheet() = EmberBottomSheet(onDismiss = {}) { Text("Sheet body") }
}

/** Fails when a clickable node in any window has no text and no content description once merged. */
fun ComposeContentTestRule.assertEveryClickableIsLabelled(where: String) {
    val unlabelled = onAllNodes(
        SemanticsMatcher("clickable without a name") { node ->
            val config = node.config
            config.contains(SemanticsActions.OnClick) &&
                config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() &&
                config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()
        },
    ).fetchSemanticsNodes()
    assertTrue("$where: ${unlabelled.size} unlabelled clickable(s) at ${unlabelled.map { it.boundsInRoot }}", unlabelled.isEmpty())
}
