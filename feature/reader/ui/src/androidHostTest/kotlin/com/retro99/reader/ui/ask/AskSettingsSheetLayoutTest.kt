package com.retro99.reader.ui.ask

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.AskSettings
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-2306 2347: the four AI services sit two by two, and Save stays on screen however long the form is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class AskSettingsSheetLayoutTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private object NoService : AskSettings {
        override val service = flowOf(AskServiceConfig())
        override suspend fun current() = AskServiceConfig()
        override suspend fun save(config: AskServiceConfig) = Unit
        override suspend fun clear() = Unit
        override fun noticeAccepted(host: String) = flowOf(false)
        override suspend fun acceptNotice(host: String) = Unit
    }

    @Before fun show() {
        rule.setContent { ParrotTheme(EmberMode.Day) { AskSettingsSheet(onDismiss = {}, settings = NoService) } }
        rule.waitForIdle()
    }

    @Test fun theFourServicesAreTwoByTwo() {
        val openAi = rule.onNodeWithText("OpenAI").getUnclippedBoundsInRoot()
        val openRouter = rule.onNodeWithText("OpenRouter").getUnclippedBoundsInRoot()
        val ollama = rule.onNodeWithText("Ollama").getUnclippedBoundsInRoot()
        val lmStudio = rule.onNodeWithText("LM Studio").getUnclippedBoundsInRoot()
        assertEquals(openAi.top, openRouter.top)
        assertEquals(ollama.top, lmStudio.top)
        assertTrue("second row below the first", ollama.top > openAi.bottom - 1.dp)
        assertTrue("two columns", openRouter.left > openAi.left && lmStudio.left > ollama.left)
    }

    @Test fun saveIsVisibleWithoutScrolling() {
        rule.onNodeWithText("Save").assertIsDisplayed()
    }
}
