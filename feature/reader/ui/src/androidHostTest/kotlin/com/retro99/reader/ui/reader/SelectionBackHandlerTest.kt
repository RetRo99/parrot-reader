package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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

/** Back with a selection showing drops it; the next Back closes the reader (as ReaderScreen wires them). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SelectionBackHandlerTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstBackClearsSelectionSecondCloses() {
        val events = mutableListOf<String>()
        var selected by mutableStateOf(true)
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
            if (selected) SelectionBackHandler { events += "dismiss"; selected = false }
        }
        back()
        assertEquals(listOf("dismiss"), events)
        back()
        assertEquals(listOf("dismiss", "close"), events)
    }

    @Test fun backWithoutSelectionCloses() {
        val events = mutableListOf<String>()
        rule.setContent {
            NavigationBackHandler(
                state = rememberNavigationEventState(NavigationEventInfo.None),
                onBackCompleted = { events += "close" },
            )
        }
        back()
        assertEquals(listOf("close"), events)
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }
}
