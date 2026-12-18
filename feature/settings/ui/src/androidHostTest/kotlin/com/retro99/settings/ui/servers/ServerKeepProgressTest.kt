package com.retro99.settings.ui.servers

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-0245: the removal's progress line is drawn, not hidden under the full-size server list. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ServerKeepProgressTest {

    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test
    fun theProgressLineIsDrawnOverAServerListThatReachesTheBottom() = runComposeUiTest {
        val servers = (1..40).map { n ->
            ServerWithStatusUiModel(
                ServerUiModel("st$n", "Home books $n", ServerType.Storyteller, "https://books$n.example.org"),
                ServerAuthState.Authenticated("st$n", "rok", 0),
            )
        }
        var progress by mutableStateOf<KeepProgress?>(null)
        setContent {
            ParrotTheme(EmberMode.Night) {
                ServerManagementScreenContent(
                    viewState = ServerManagementViewState(isLoading = false, servers = servers, keepProgress = progress),
                    intentDispatcher = IntentDispatcher {}, failedLoginServerIds = emptySet(), onBack = {}, onOpenSyncAndBackup = {}, onSignOutOfParrotCloud = {},
                )
            }
        }
        val without = onRoot().captureToImage().toPixelMap()

        progress = KeepProgress(2, 5)
        waitForIdle()
        val line = onNodeWithText("Keeping downloaded books: 2 of 5 done.")
        line.assertIsDisplayed()
        val bounds = line.fetchSemanticsNode().boundsInRoot
        val with = onRoot().captureToImage().toPixelMap()

        // Text that is drawn changes the pixels under it; text hidden behind the list changes none.
        var changed = 0
        for (x in bounds.left.toInt() until bounds.right.toInt()) for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
            if (with[x, y] != without[x, y]) changed++
        }
        assertTrue("the progress text is hidden behind the list ($changed pixels changed)", changed > 20)
    }
}
