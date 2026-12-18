package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The focus ring shows on keyboard focus only, in every mode: e-ink has no ripples to lean on. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EmberFocusRingTest(private val mode: EmberMode) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun modes() = EmberMode.entries.map { arrayOf<Any>(it) }

        private const val BUTTON = "button"
    }

    val compose = createComposeRule()

    // The rule starts a ComponentActivity, which this library's manifest does not have (as Shot does).
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private var accent = Color.Unspecified
    private var background = Color.Unspecified
    private lateinit var inputModes: InputModeManager

    private fun showButton() = compose.setContent {
        ParrotTheme(mode) {
            accent = Ember.colors.accent
            background = Ember.colors.bg
            inputModes = LocalInputModeManager.current
            Box(Modifier.background(Ember.colors.bg).padding(16.dp)) {
                EmberButton("Read", {}, Modifier.testTag(BUTTON))
            }
        }
    }

    /** The pixel 3dp left of the button, in the middle of the ring's 2dp stroke. */
    private fun ringPixel(): Color {
        val bounds = compose.onNodeWithTag(BUTTON).fetchSemanticsNode().boundsInRoot
        val x = bounds.left.toInt() - with(compose.density) { 3.dp.roundToPx() }
        return compose.onRoot().captureToImage().toPixelMap()[x, bounds.center.y.toInt()]
    }

    @Test
    fun tabShowsTheRing() {
        showButton()
        // What a Tab or arrow key does on a device: keyboard mode, then focus.
        compose.runOnIdle { inputModes.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag(BUTTON).requestFocus()
        compose.onNodeWithTag(BUTTON).assertIsFocused()
        assertEquals(accent, ringPixel())
    }

    @Test
    fun aTapShowsNoRing() {
        showButton()
        compose.onNodeWithTag(BUTTON).performClick()
        compose.onNodeWithTag(BUTTON).assertIsNotFocused()
        assertEquals(background, ringPixel())
    }
}
