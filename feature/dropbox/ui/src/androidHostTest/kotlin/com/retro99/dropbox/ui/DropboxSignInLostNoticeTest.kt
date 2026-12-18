package com.retro99.dropbox.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.EmberSnackbarHost
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DropboxSignInLostNoticeTest {
    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test
    fun interruptedSignInOffersRetry() = runComposeUiTest {
        val callbacks = DropboxOAuthCallbackRegistry()
        var retries = 0
        callbacks.handleRedirect("${DropboxOAuthCallbackRegistry.CALLBACK}?code=example&state=lost")
        setContent {
            ParrotTheme(EmberMode.Night) {
                DropboxSignInLostNotice(onRetry = { retries++ }, callbacks = callbacks) {}
            }
        }
        onNodeWithText("Dropbox sign-in didn’t finish. Please try again.").assertExists()
        onNodeWithText("Try again").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun retryIsAvailableWhileAnotherNoticeWaitsForAction() = runComposeUiTest {
        val callbacks = DropboxOAuthCallbackRegistry()
        var retries = 0
        setContent {
            ParrotTheme(EmberMode.Night) {
                val host = remember { SnackbarHostState() }
                LaunchedEffect(host) {
                    host.showSnackbar("Could not save the button position", duration = SnackbarDuration.Indefinite)
                }
                DropboxSignInLostNotice(onRetry = { retries++ }, callbacks = callbacks) {
                    EmberSnackbarHost(host)
                }
            }
        }

        onNodeWithText("Could not save the button position").assertExists()
        runOnIdle {
            callbacks.handleRedirect("${DropboxOAuthCallbackRegistry.CALLBACK}?code=example&state=lost")
        }
        onNodeWithText("Try again").performClick()
        assertEquals(1, retries)
        onNodeWithText("Could not save the button position").assertExists()
    }

}
