package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A secret field tells the accessibility tree it is a password and never hands over what was typed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PasswordSemanticsTest {
    val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private fun secret(visible: Boolean) = compose.setContent {
        ParrotTheme(EmberMode.Day) {
            EmberTextField(
                value = "hunter2", onValueChange = {}, label = "Password",
                visualTransformation = if (visible) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.testTag("f"),
            )
        }
    }

    @Test
    fun hiddenSecretIsAPasswordNodeWithNoPlainText() {
        secret(visible = false)
        val config = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config
        assertTrue(config.contains(SemanticsProperties.Password))
        val exposed = listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
            (config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList())
        assertFalse(exposed.toString(), exposed.any { "hunter2" in it })
    }
}
