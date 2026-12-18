package com.retro99.cloudaccount.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The failed-delete snackbar must stay up after the screen tells the view model it was shown. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class CloudPreparedAudioSnackbarTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val crossing = CloudPreparedAudioBook("crossing", "The Crossing", null, 1, 20, true, listOf("c1"), 20)

    @Test
    fun `a failed delete shows the snackbar`() {
        var state by mutableStateOf(CloudPreparedAudioViewState(books = listOf(crossing), isLoading = false, deleteFailed = true))
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                ProvideWindowWidthClass {
                    CloudPreparedAudioContent(state, IntentDispatcher { intent ->
                        if (intent == CloudPreparedAudioIntent.OnDeleteFailedShown) state = state.copy(deleteFailed = false)
                    })
                }
            }
        }

        compose.onNodeWithText("Couldn’t delete. Try again.").assertExists()
    }
}
