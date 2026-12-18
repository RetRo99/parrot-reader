package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.testing.Shot
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderThemeUi
import kotlin.test.assertEquals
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
class ReaderQuickDisplayTest {
    @get:Rule(order = 0)
    val window = object : ExternalResource() {
        override fun before() {
            Shot.PhoneDay.prepare()
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun changesSizeAndThemeAndOffersEachSettingsDestination() {
        var settings by mutableStateOf(ReaderSettingsUiModel())
        var appearanceRequests = 0
        var fullSettingsRequests = 0
        rule.setContent {
            Frame(EmberMode.Day) {
                ReaderQuickDisplay(
                    settings = settings,
                    popover = false,
                    onSettings = { settings = it },
                    onDismiss = {},
                    onOpenAppearance = { appearanceRequests++ },
                    onOpenAllSettings = { fullSettingsRequests++ },
                )
            }
        }
        rule.onNodeWithText("100%").assertExists()
        rule.onNodeWithContentDescription("Increase Text size").performClick()
        rule.onNodeWithText("105%").assertExists()
        rule.onNodeWithText("Sepia").performClick()
        rule.onNodeWithText("Sepia").assertIsSelected()
        rule.onNodeWithText("E-ink mode").performClick()
        rule.onNodeWithText("All reader settings").performClick()
        rule.runOnIdle {
            assertEquals(1.05, settings.fontSize)
            assertEquals(ReaderThemeUi.SEPIA, settings.theme)
            assertEquals(1, appearanceRequests)
            assertEquals(1, fullSettingsRequests)
        }
    }
}
