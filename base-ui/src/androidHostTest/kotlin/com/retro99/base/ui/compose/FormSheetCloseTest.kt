package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Ember handoff §6 (D5): a form in the wide web dialog has one close control, its Cancel; other sheets keep the ×. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FormSheetCloseTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun wide(content: @Composable () -> Unit) = rule.setContent {
        ParrotTheme(EmberMode.Day) { CompositionLocalProvider(LocalWebPointerLayout provides true) { content() } }
    }

    @Test
    fun aFormSheetOnTheWideWebHasCancelAndNoCloseButton() {
        var dismissed = 0
        wide { EmberFormSheet(title = "Custom headers", onDismiss = { dismissed++ }, actionLabel = "Save", onAction = {}, cancelLabel = "Cancel") { Text("Fields") } }
        rule.onAllNodesWithContentDescription("Close").assertCountEquals(0)
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun aPlainSheetOnTheWideWebKeepsItsCloseButton() {
        wide { EmberBottomSheet(onDismiss = {}) { Text("Sheet") } }
        rule.onAllNodesWithContentDescription("Close").assertCountEquals(1)
    }
}
