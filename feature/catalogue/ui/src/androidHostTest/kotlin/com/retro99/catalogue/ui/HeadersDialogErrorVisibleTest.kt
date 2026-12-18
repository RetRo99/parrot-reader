package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.access.ServerAccessSection
import com.retro99.server.api.ServerType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A half-typed header row is answered with an error the person can see, even in a short window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h360dp-port-mdpi")
class HeadersDialogErrorVisibleTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun saveWithOnlyAnameScrollsToTheError() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ServerAccessSection(ServerType.Audiobookshelf, "https://abs.example", emptyList(), null, true, {}, {})
            }
        }
        rule.onNodeWithText("Custom headers").performClick()
        rule.onNode(hasSetTextAction() and hasContentDescription("Header name")).performTextInput("X-Half")
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Enter a value.").assertIsDisplayed()
    }

    @Test
    fun addHeaderIsAlwaysThereAndChecksWhenPressed() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                ServerAccessSection(ServerType.Audiobookshelf, "https://abs.example", emptyList(), null, true, {}, {})
            }
        }
        rule.onNodeWithText("Custom headers").performClick()
        rule.onNodeWithText("Add header").assertIsEnabled()
        rule.onNodeWithText("Add header").performScrollTo().performClick()
        rule.onNodeWithText("Enter a header name.").assertExists()
    }
}
