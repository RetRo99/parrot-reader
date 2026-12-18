package com.retro99.cloudaccount.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.cloudaccount.domain.model.CloudAuthState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The keyboard walks every control of the signed-out form in reading order, and back (web P1, 09-cloud.md). */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h900dp-land-mdpi")
class CloudAccountFocusOrderTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var inputMode: InputModeManager

    private fun show(state: CloudAccountViewState) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            ParrotTheme(EmberMode.Night) {
                ProvideWindowWidthClass {
                    androidx.compose.runtime.CompositionLocalProvider(com.retro99.base.ui.compose.LocalCloudBookStorageEnabled provides true) { CloudAccountScreenContent(state, TextFieldState(), TextFieldState(), IntentDispatcher {}) }
                }
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasContentDescription("Email") and hasSetTextAction()).requestFocus()
    }

    private fun focusedName(): String {
        val node = compose.onNode(isFocused()).fetchSemanticsNode()
        return node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            ?: "link" // the Terms and Privacy links inside the checkbox sentence
    }

    private fun walk(steps: Int, back: Boolean = false): List<String> = buildList {
        add(focusedName())
        repeat(steps) {
            compose.onNode(isFocused()).performKeyInput {
                if (back) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab)
            }
            compose.waitForIdle()
            add(focusedName())
        }
    }

    private val signIn = CloudAccountViewState(authState = CloudAuthState.SignedOut, isLoading = false, isSubmitEnabled = true)

    // On the web a focused control inside a text field leaves the browser's focus in the field's
    // input, so Tab went back to the field and on to the eye again: the eye sits beside the field.
    @Test
    fun passwordEyeIsNotInsideThePasswordField() {
        show(signIn)
        compose.onNode(hasContentDescription("Show password")).assert(hasAnyAncestor(hasSetTextAction()).not())
    }

    @Test
    fun tabWalksTheSignInFormInReadingOrder() {
        show(signIn)
        val order = listOf("Email", "Forgot password?", "Password", "Show password", "Sign in", "Continue with Google", "Create an account")
        assertEquals(order, walk(order.size - 1))
    }

    @Test
    fun shiftTabWalksTheSignInFormBack() {
        show(signIn)
        walk(6)
        assertEquals(
            listOf("Create an account", "Continue with Google", "Sign in", "Show password", "Password", "Forgot password?", "Email"),
            walk(6, back = true),
        )
    }

    @Test
    fun tabWalksTheCreateAccountFormInReadingOrder() {
        show(signIn.copy(mode = CloudAccountMode.CreateAccount))
        val order = listOf(
            "Email", "Password", "Show password", "I agree to the Terms of Service (including the Parrot Cloud book storage terms) and the Privacy Policy.", "link", "link", "Create account", "Continue with Google", "Sign in",
        )
        assertEquals(order, walk(order.size - 1))
    }
}
