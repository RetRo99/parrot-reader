package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class SheetHandleLayoutTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theDismissActionCoversTheHandleAndKeepsItsFocusBoundsLocal() {
        var dismisses = 0
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                EmberBottomSheet(onDismiss = { dismisses++ }) { Text("Sheet") }
            }
        }
        val handle = rule.onNodeWithContentDescription("Close")
        val bounds = handle.getBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue("handle focus bounds are $width wide", width in 48.dp..56.dp)
        handle.performClick()
        assertEquals(1, dismisses)
    }
}
