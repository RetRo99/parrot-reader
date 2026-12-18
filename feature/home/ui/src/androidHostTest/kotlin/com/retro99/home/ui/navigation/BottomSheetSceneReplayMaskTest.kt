package com.retro99.home.ui.navigation

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation3.runtime.NavEntry
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.testing.textShownInSessionReplay
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

/** QA-BUG-1196: a sheet hosted by the home navigation is a window of its own and shows no text in a recording under the reader. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BottomSheetSceneReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aHostedSheetShowsNoTextInARecordingUnderTheReader() {
        val entry = NavEntry<Any>(key = "sheet") { Text("private sheet text") }
        val scene = BottomSheetScene<Any>("sheet", emptyList(), emptyList(), entry, BottomSheetConfig(), onBack = {})
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) { scene.content() }
            }
        }
        rule.waitForIdle()
        val roots = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        // Material's own "Drag handle" label is not content; only what the destination shows matters.
        val clear = roots.flatMap { it.textShownInSessionReplay() }.filter { it != "Drag handle" }
        assertTrue(clear.isEmpty(), "sheet text in the clear: $clear")
    }
}
