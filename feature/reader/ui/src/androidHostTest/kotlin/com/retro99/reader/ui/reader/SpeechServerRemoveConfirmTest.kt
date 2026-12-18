package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ember pass (H1): "Remove this server…" asks first; only the dialog's "Remove" clears the server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class SpeechServerRemoveConfirmTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private var clears = 0
    private var removed = 0
    private var stored = SpeechEndpointConfig(baseUrl = "https://tts.example.com/v1", model = "tts-1", voice = "alloy")

    private val settings = object : SpeechEndpointSettings {
        override val config get() = flowOf(stored)
        override suspend fun current() = stored
        override suspend fun save(config: SpeechEndpointConfig, keyTyped: Boolean) = Unit
        override suspend fun clear() { clears++ }
        override fun noticeAccepted(origin: String) = flowOf(true)
        override suspend fun isNoticeAccepted(origin: String) = true
        override suspend fun acceptNotice(origin: String) = Unit
    }
    private val engine = object : SpeechEndpointEngine {
        override suspend fun speak(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult = SpeechResult.Audio(ByteArray(0))
    }

    private fun show() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                SpeechServerSheet(onDismiss = {}, onSaved = {}, onRemoved = { removed++ }, settings = settings, engine = engine)
            }
        }
        rule.waitForIdle()
    }

    private fun showRemoveDialog() {
        show()
        rule.onNodeWithText("Remove this server…").performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun tapAsksFirstAndClearsNothing() {
        showRemoveDialog()
        rule.onNodeWithText("Remove this server?").assertIsDisplayed()
        assertEquals(0, clears)
    }

    @Test fun cancelKeepsTheServer() {
        showRemoveDialog()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove this server?").assertDoesNotExist()
        assertEquals(0, clears)
        assertEquals(0, removed)
    }

    @Test fun confirmClearsAndReportsRemoved() {
        showRemoveDialog()
        rule.onNodeWithText("Remove").performClick()
        rule.waitForIdle()
        assertEquals(1, clears)
        assertEquals(1, removed)
    }

    @Test fun aNewerServerShowsWhySaveIsUnavailableAndCanBeRemoved() {
        stored = SpeechEndpointConfig(fromNewerApp = true)
        show()

        rule.onNodeWithText("A server made by a newer version of Parrot", substring = true)
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save and use this server").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Remove this server…").performScrollTo().assertIsDisplayed()
    }
}
