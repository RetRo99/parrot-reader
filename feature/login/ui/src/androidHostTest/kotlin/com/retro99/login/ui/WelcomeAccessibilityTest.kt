package com.retro99.login.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.login.ui.welcome.WelcomeScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Welcome on a phone with text at 200%: the title is a heading and every choice can be reached. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class WelcomeAccessibilityTest {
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
    fun iphoneWelcomeKeepsTheChoicesApartFromTheTagline() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                Box(Modifier.requiredSize(402.dp, 800.dp)) {
                    ProvideWindowWidthClass {
                        WelcomeScreen(
                            isDebug = false,
                            onServerClick = {},
                            onCloudCreateAccountClick = {},
                            onCloudSignInClick = {},
                            onPhoneFilesClick = {},
                            onCompactLayoutAvailable = {},
                            iosPlatform = true,
                        )
                    }
                }
            }
        }
        val tagline = compose.onNode(hasText("Every word highlighted as it’s read aloud.")).getUnclippedBoundsInRoot()
        val choices = compose.onNode(hasText("Where are your books?")).getUnclippedBoundsInRoot()
        val gap = choices.top - tagline.bottom
        assertTrue("Expected at least 16dp before the choices, got $gap", gap >= 16.dp)
        compose.onNode(hasContentDescription("Sign in to Parrot Cloud")).assertIsDisplayed()
    }

    @Test
    fun everyChoiceIsReachableAtFontScaleTwo() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    ProvideWindowWidthClass {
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
        compose.onNode(hasText("Parrot") and isHeading()).assertExists()
        listOf(
            "Use Parrot Cloud",
            "Connect Storyteller or Audiobookshelf",
            "Open book files on this phone",
            "Sign in to Parrot Cloud",
        ).forEach { description ->
            compose.onNode(hasContentDescription(description)).performScrollTo().assertIsDisplayed()
        }
    }
}
