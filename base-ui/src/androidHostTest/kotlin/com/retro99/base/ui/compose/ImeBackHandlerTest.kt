package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-0904: Back with the keyboard up hides it and leaves the sheet; the next Back closes the sheet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImeBackHandlerTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstBackHidesKeyboardSecondClosesSheet() {
        val events = mutableListOf<String>()
        var imeVisible by mutableStateOf(true)
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            HideKeyboardOnBack(imeVisible) { events += "hide"; imeVisible = false }
        }
        back()
        assertEquals(listOf("hide"), events)
        back()
        assertEquals(listOf("hide", "close"), events)
    }

    @Test fun backWithoutKeyboardCloses() {
        val events = mutableListOf<String>()
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            HideKeyboardOnBack(false) { events += "hide" }
        }
        back()
        assertEquals(listOf("close"), events)
    }

    /** Hide is composed first (lowest priority), the sheet's own handler after it: the keyboard coming up must still win. */
    @Test fun childHandlerBelowHideDoesNotRunWhileKeyboardIsUp() {
        val events = mutableListOf<String>()
        var imeVisible by mutableStateOf(false)
        rule.setContent {
            HideKeyboardOnBack(imeVisible) { events += "hide"; imeVisible = false }
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "child" },
            )
        }
        rule.runOnUiThread { imeVisible = true }
        rule.waitForIdle()
        back()
        assertEquals(listOf("hide"), events)
        back()
        assertEquals(listOf("hide", "child"), events)
    }

    /** An IME inset above 0 while the keyboard is not shown (docked in another window, frame after it hid) must not eat Back. */
    @Test fun backIsNotSwallowedWhenImeInsetIsUpButKeyboardIsNotShown() {
        val events = mutableListOf<String>()
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            HideKeyboardOnBack()
        }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
            .setVisible(WindowInsetsCompat.Type.ime(), false)
            .build()
        rule.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets) }
        rule.waitForIdle()
        back()
        assertEquals(listOf("close"), events)
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }
}
