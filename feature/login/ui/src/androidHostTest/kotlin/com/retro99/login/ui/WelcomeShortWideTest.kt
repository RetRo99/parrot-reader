package com.retro99.login.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.login.ui.welcome.WelcomeScreen
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Welcome on a short wide window (a phone turned sideways): every choice must be reachable by scrolling. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w832dp-h384dp-land-xxhdpi")
class WelcomeShortWideTest {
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
    fun artworkCoversEndBeforeTheFeatureChips() {
        showWelcome()
        val chips = compose.onNode(hasContentDescription("Works offline · Any device · E-ink ready"))
        val covers = compose.onAllNodesWithTag("welcome-back-cover", useUnmergedTree = true).assertCountEquals(2)
        val chipsTop = chips.fetchSemanticsNode().boundsInRoot.top
        repeat(2) { index ->
            val bottom = covers[index].fetchSemanticsNode().boundsInRoot.bottom
            assertTrue(bottom <= chipsTop, "Artwork ends at $bottom, feature chips start at $chipsTop")
        }
    }

    private fun showWelcome() {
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
    }

    @Test
    fun everyChoiceCanBeScrolledIntoView() {
        showWelcome()
        // The buttons carry their accessibility text, not their label (clearAndSetSemantics).
        listOf(
            "Use Parrot Cloud", // Parrot Cloud
            "Connect Storyteller or Audiobookshelf", // Storyteller or Audiobookshelf
            "Open book files on this phone", // Phone files
            "Sign in to Parrot Cloud", // Sign in
        ).forEach { description ->
            compose.onNode(hasContentDescription(description)).performScrollTo().assertIsDisplayed()
        }
    }
}
