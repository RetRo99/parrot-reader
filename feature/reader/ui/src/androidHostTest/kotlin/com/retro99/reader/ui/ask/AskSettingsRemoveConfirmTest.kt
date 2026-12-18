package com.retro99.reader.ui.ask

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.AskSettings
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ember pass (H2): "Remove this service…" asks first; only the dialog's "Remove" clears the service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class AskSettingsRemoveConfirmTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private var clears = 0
    private var dismissed = 0
    private val stored = AskServiceConfig("https://api.openai.com/v1", "gpt", "k")

    private val settings = object : AskSettings {
        override val service = flowOf(stored)
        override suspend fun current() = stored
        override suspend fun save(config: AskServiceConfig) = Unit
        override suspend fun clear() { clears++ }
        override fun noticeAccepted(host: String) = flowOf(false)
        override suspend fun acceptNotice(host: String) = Unit
    }

    @Before fun show() {
        rule.setContent { ParrotTheme(EmberMode.Day) { AskSettingsSheet(onDismiss = { dismissed++ }, settings = settings) } }
        rule.waitForIdle()
        rule.onNodeWithText("Remove this service…").performClick()
        rule.waitForIdle()
    }

    @Test fun tapAsksFirstAndClearsNothing() {
        rule.onNodeWithText("Remove this service?").assertIsDisplayed()
        assertEquals(0, clears)
    }

    @Test fun cancelKeepsTheService() {
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove this service?").assertDoesNotExist()
        assertEquals(0, clears)
        assertEquals(0, dismissed)
    }

    @Test fun confirmClearsAndCloses() {
        rule.onNodeWithText("Remove").performClick()
        rule.waitForIdle()
        assertEquals(1, clears)
        assertEquals(1, dismissed)
    }
}
