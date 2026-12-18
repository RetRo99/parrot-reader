package com.retro99.login.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.login.ui.welcome.WelcomeScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2367: Welcome sideways shows every choice at once, with no scrolling. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w832dp-h384dp-land-xxhdpi")
class WelcomeSideBySideTest {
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
    fun everyChoiceShowsWithoutScrolling() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ProvideWindowWidthClass {
                    Box(Modifier.size(832.dp, 384.dp)) {
                        WelcomeScreen(
                            isDebug = false,
                            onServerClick = {},
                            onCloudCreateAccountClick = {},
                            onCloudSignInClick = {},
                            onPhoneFilesClick = {},
                            onCompactLayoutAvailable = {},
                        )
                    }
                }
            }
        }
        listOf(
            "Use Parrot Cloud",
            "Connect Storyteller or Audiobookshelf",
            "Open book files on this phone",
            "Sign in to Parrot Cloud",
        ).forEach { description -> compose.onNode(hasContentDescription(description)).assertIsDisplayed() }
    }
}
