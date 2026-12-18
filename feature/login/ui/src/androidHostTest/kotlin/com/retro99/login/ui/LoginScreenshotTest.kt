package com.retro99.login.ui

import androidx.compose.foundation.text.input.TextFieldState
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.login.ui.login.LoginScreenContent
import com.retro99.login.ui.login.LoginViewState
import com.retro99.login.ui.welcome.WelcomeScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Welcome and the server sign-in screen (wide-layout plan, Run 5). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LoginScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    @Test
    fun welcome() = shot.capture("Welcome", page = false) {
        WelcomeScreen(
            isDebug = false,
            onServerClick = {},
            onCloudCreateAccountClick = {},
            onCloudSignInClick = {},
            onPhoneFilesClick = {},
            onCompactLayoutAvailable = {},
        )
    }

    /** Storyteller selected, empty fields, address check idle, no error. */
    @Test
    fun login() = shot.capture("Login", page = false) {
        LoginScreenContent(
            urlState = TextFieldState(),
            usernameState = TextFieldState(),
            passwordState = TextFieldState(),
            viewState = LoginViewState(),
            isExistingServerLogin = false,
            intentDispatcher = IntentDispatcher {},
            onBackClick = {},
            onCatalogueAddSelected = {},
        )
    }
}
