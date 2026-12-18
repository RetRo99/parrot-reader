package com.retro99.dropbox.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The add and reconnect flow's moves between its two screens, with stand-ins for the screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DropboxFlowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val reloads = mutableListOf<Int>()

    private fun start(pick: String?, reconnect: String? = null, finished: () -> Unit = {}, signedInAs: String? = null, forAudio: Boolean = false) = compose.setContent {
        DropboxFlow(
            onClose = {}, onFinished = finished, reconnectServerId = reconnect, pickServerId = pick, forAudio = forAudio,
            picker = { id, _, _, onReconnect, key ->
                reloads += key
                Text("picker $id", Modifier.clickable { onReconnect() })
            },
            connect = { id, _, onConnected -> Text("connect for $id", Modifier.clickable { onConnected(signedInAs ?: id ?: "new", signedInAs == null && id != null) }) },
        )
    }

    @Test
    fun `the pickers Reconnect signs in again for its server and returns to the picker`() {
        start(pick = "srv-1")
        compose.onNodeWithText("picker srv-1").performClick()
        compose.onNodeWithText("connect for srv-1").assertExists()
        compose.onNodeWithText("connect for srv-1").performClick()
        compose.onNodeWithText("picker srv-1").assertExists()
        assert(reloads.last() == 1) { "the picker is told to list again: $reloads" }
    }

    @Test
    fun `the pickers Reconnect with another account lists the new server`() {
        start(pick = "srv-1", signedInAs = "srv-2")
        compose.onNodeWithText("picker srv-1").performClick()
        compose.onNodeWithText("connect for srv-1").performClick()
        compose.onNodeWithText("picker srv-2").assertExists()
    }

    @Test
    fun `a sign in from the audio offer finishes without the book folder picker`() {
        var done = 0
        start(pick = null, finished = { done++ }, forAudio = true)
        compose.onNodeWithText("connect for null").performClick()
        assert(done == 1) { "finished $done times" }
    }
}
