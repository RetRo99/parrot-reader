package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.analytics.api.SavedLogInfo
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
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
@Config(sdk = [34])
class DiagnosticsSettingsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()
    private val intents = mutableListOf<DiagnosticsIntent>()

    @Test
    fun turningLoggingOnDoesNotPretendThatLogsAlreadyExist() {
        show(DiagnosticsViewState(isLoggingEnabled = true))
        compose.onNode(hasText("Share logs") and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("Clear logs…") and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("Nothing to share yet")).assertExists()
    }

    @Test
    fun turningLoggingOffLeavesExistingLogsShareableAndClearable() {
        show(DiagnosticsViewState(savedLogs = SavedLogInfo(42)))
        compose.onNode(hasText("Logging is off. These logs were saved earlier.")).assertExists()
        compose.onNode(hasText("42 B")).assertExists()
        compose.onNode(hasText("Share logs") and hasClickAction()).performScrollTo().assertIsEnabled().performClick()
        compose.onNode(hasText("Clear logs…") and hasClickAction()).performScrollTo().assertIsEnabled().performClick()
        assertTrue(DiagnosticsIntent.OnShareLogsClicked in intents)
        assertTrue(DiagnosticsIntent.OnClearLogsClicked in intents)
    }

    @Test
    fun theWebIdentifiesItsLogAsTabOnlyAndKeepsClearBehindConfirmation() {
        show(DiagnosticsViewState(savedLogs = SavedLogInfo(42), showClearLogsConfirmation = true), isWeb = true)
        compose.onNode(hasText("Keep a log in this tab")).assertExists()
        compose.onNode(hasText("This deletes the saved log in this tab. It can’t be undone.")).assertExists()
        compose.onNode(hasText("Cancel") and hasClickAction()).performClick()
        assertTrue(DiagnosticsIntent.OnClearLogsDismissed in intents)
    }

    @Test
    fun clearingMovesFocusToTheEmptyLogStatus() {
        show(DiagnosticsViewState(showLogsClearedMessage = true))
        compose.onNode(hasText("No saved logs")).assertIsFocused()
        compose.onNode(hasText("Logs cleared")).assertExists()
    }

    private fun show(state: DiagnosticsViewState, isWeb: Boolean = false) {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                DiagnosticsScreenContent(state, onBack = {}, IntentDispatcher { intents += it }, showTitle = true, isWeb = isWeb)
            }
        }
    }
}
