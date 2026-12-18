package com.retro99.login.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.login.ui.login.LoginScreenContent
import com.retro99.login.ui.login.LoginViewState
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

/**
 * Redesign A6: the Add books page has one Connect a source door and no Dropbox door of its own, so the flow
 * behind it must still offer Dropbox (and the catalogue and server types).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2800dp-port-xxhdpi")
class ConnectSourceDropboxTest {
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
    fun `the connect flow offers Dropbox and opens it`() {
        val opened = mutableListOf<String>()
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ProvideWindowWidthClass {
                    LoginScreenContent(
                        urlState = TextFieldState(), usernameState = TextFieldState(), passwordState = TextFieldState(),
                        viewState = LoginViewState(), isExistingServerLogin = false, intentDispatcher = IntentDispatcher {},
                        onBackClick = {}, onCatalogueAddSelected = { opened += "catalogue" }, onDropboxSelected = { opened += "dropbox" },
                    )
                }
            }
        }
        compose.onNodeWithText("Server type", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Storyteller").assertIsDisplayed().performClick()
        compose.onNodeWithText("Audiobookshelf").assertIsDisplayed()
        compose.onNodeWithText("Dropbox").assertIsDisplayed().performClick()
        assertEquals(listOf("dropbox"), opened)
    }
}
