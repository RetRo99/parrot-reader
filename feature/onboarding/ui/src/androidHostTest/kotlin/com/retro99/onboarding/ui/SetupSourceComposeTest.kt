package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.SetupSource
import com.retro99.onboarding.domain.StepId
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2890 to 2892: a connected source shows on step 2; no step says "Coming soon". */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-port-xxhdpi")
class SetupSourceComposeTest {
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
    fun aConnectedSourceShowsItsRowAndFrankensteinStaysTheMainAction() {
        val c = testController().also { it.go(StepId.Book) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                Box(Modifier.fillMaxSize()) {
                    BookStepContent(c.state.value, LayoutKind.Phone, FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook, connected = listOf(SetupSource.Audiobookshelf))
                }
            }
        }
        compose.onNodeWithText("Audiobookshelf connected. Its books will be in your Library.").assertExists()
        compose.onNodeWithText("Frankenstein", substring = true).assertExists()
    }

    @Test
    fun everySourceConnectedNowHasItsRowAndNoneHasNoRow() {
        val c = testController().also { it.go(StepId.Book) }
        var connected by mutableStateOf(listOf(SetupSource.Audiobookshelf, SetupSource.Opds))
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                Box(Modifier.fillMaxSize()) {
                    BookStepContent(c.state.value, LayoutKind.Phone, FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook, connected = connected)
                }
            }
        }
        compose.onAllNodesWithTag("book-source-connected").assertCountEquals(2)
        compose.onNodeWithText("Audiobookshelf connected. Its books will be in your Library.").assertExists()
        connected = emptyList()
        compose.onAllNodesWithTag("book-source-connected").assertCountEquals(0)
    }

    @Test
    fun noStepRendersComingSoon() {
        // The step the old code left setup on after a source was picked: nothing draws it.
        val c = testController().also { it.finish() }
        compose.setContent {
            ParrotTheme(EmberMode.Night) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }) }
        }
        compose.onNodeWithText("Coming soon").assertDoesNotExist()
    }
}
