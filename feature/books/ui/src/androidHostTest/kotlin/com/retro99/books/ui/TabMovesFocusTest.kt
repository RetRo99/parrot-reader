package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.platform.testTag
import com.retro99.books.ui.edit.tabMovesFocus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Tab in a multi-line field moves focus and never types a tab; Shift+Tab goes back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class TabMovesFocusTest {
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
    fun tabAndShiftTabMoveFocusWithoutTyping() {
        val text = mutableStateOf("abc")
        compose.setContent {
            Column {
                BasicTextField("", {}, Modifier.testTag("before"))
                BasicTextField(text.value, { text.value = it }, Modifier.testTag("multi").tabMovesFocus())
                BasicTextField("", {}, Modifier.testTag("after"))
            }
        }
        compose.onNodeWithTag("multi").performClick()
        compose.onNodeWithTag("multi").performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithTag("after").assertIsFocused()
        assertEquals("abc", text.value)
        compose.onNodeWithTag("multi").requestFocus()
        compose.onNodeWithTag("multi").performKeyInput {
            keyDown(Key.ShiftLeft); pressKey(Key.Tab); keyUp(Key.ShiftLeft)
        }
        compose.onNodeWithTag("before").assertIsFocused()
        assertEquals("abc", text.value)
    }
}
